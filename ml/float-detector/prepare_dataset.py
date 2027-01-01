#!/usr/bin/env python3
"""Prepare the float-detector dataset: validate, split by session, emit layouts.

Input layout (one directory per recording session — a session is one
continuous recording at one spot/day; sessions are NEVER split across
train/val/test, otherwise near-identical frames leak between sets):

    <src>/<session>/img_0001.jpg
    <src>/<session>/img_0001.txt     # YOLO format: "0 cx cy w h" per line

Output layout (default <dst>):

    images/{train,val,test}/...      # copies, names prefixed with the session
    labels/{train,val,test}/...      # canonical YOLO .txt (background = empty)
    annotations/instances_{train,val,test}.json   # COCO JSON for NanoDet training
    manifest.json                    # counts, session assignment, errors, params

Stdlib only (no OpenCV/Pillow needed). See docs/DETECTOR-DATASET.md.
"""

import argparse
import json
import random
import shutil
import struct
import sys
from pathlib import Path

IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".gif", ".bmp", ".webp"}
CLASS_ID = 0
CLASS_NAME = "float"


def image_size(path: Path):
    """(width, height) parsed from PNG/JPEG/GIF headers (stdlib only)."""
    data = path.read_bytes()[:64 * 1024]
    if len(data) >= 24 and data[:8] == b"\x89PNG\r\n\x1a\n":
        w, h = struct.unpack(">II", data[16:24])
        return w, h
    if len(data) >= 10 and data[:6] in (b"GIF87a", b"GIF89a"):
        w, h = struct.unpack("<HH", data[6:10])
        return w, h
    if len(data) >= 4 and data[:2] == b"\xff\xd8":  # JPEG SOI
        i = 2
        while i + 9 < len(data):
            if data[i] != 0xFF:
                i += 1
                continue
            marker = data[i + 1]
            if marker in (0xC0, 0xC2):  # SOF0/SOF2: len, precision, height, width
                h, w = struct.unpack(">HH", data[i + 5:i + 9])
                return w, h
            if marker in (0x01, 0xD8) or 0xD0 <= marker <= 0xD9:
                i += 2  # standalone markers have no length field
                continue
            seg_len = struct.unpack(">H", data[i + 2:i + 4])[0]
            i += 2 + seg_len
        raise ValueError(f"no SOF marker found in JPEG: {path}")
    raise ValueError(f"unsupported image format (need PNG/JPEG/GIF): {path}")


def validate_label_file(path: Path):
    """Return (boxes, errors); boxes are (cls, cx, cy, w, h) normalized tuples."""
    boxes, errors = [], []
    for lineno, raw in enumerate(path.read_text().splitlines(), 1):
        line = raw.strip()
        if not line:
            continue
        parts = line.split()
        if len(parts) != 5:
            errors.append(f"{path.name}:{lineno}: expected 5 values, got {len(parts)}")
            continue
        try:
            cls = int(parts[0])
            cx, cy, w, h = (float(v) for v in parts[1:])
        except ValueError:
            errors.append(f"{path.name}:{lineno}: non-numeric value in {line!r}")
            continue
        if cls != CLASS_ID:
            errors.append(f"{path.name}:{lineno}: class {cls} != {CLASS_ID} ({CLASS_NAME})")
        elif not (0.0 < cx <= 1.0 and 0.0 < cy <= 1.0 and 0.0 < w <= 1.0 and 0.0 < h <= 1.0):
            errors.append(f"{path.name}:{lineno}: values must be in (0, 1], got {line!r}")
        elif cx - w / 2 < -1e-6 or cx + w / 2 > 1 + 1e-6 or cy - h / 2 < -1e-6 or cy + h / 2 > 1 + 1e-6:
            errors.append(f"{path.name}:{lineno}: box extends outside the image: {line!r}")
        else:
            boxes.append((cls, cx, cy, w, h))
    return boxes, errors


def split_sessions(session_names, seed=42):
    """Deterministic group split: whole sessions only, ~70/15/15 by session count."""
    shuffled = sorted(session_names)
    random.Random(seed).shuffle(shuffled)
    n = len(shuffled)
    if n == 0:
        return {"train": [], "val": [], "test": []}
    if n == 1:
        return {"train": shuffled, "val": [], "test": []}
    if n == 2:
        return {"train": shuffled[:1], "val": shuffled[1:], "test": []}
    n_test = max(1, round(n * 0.15))
    n_val = max(1, round(n * 0.15))
    test = shuffled[:n_test]
    val = shuffled[n_test:n_test + n_val]
    train = shuffled[n_test + n_val:]
    return {"train": train, "val": val, "test": test}


def discover_sessions(src: Path):
    """Map session name -> sorted image paths (subdirs containing images)."""
    sessions = {}
    for child in sorted(src.iterdir()):
        if not child.is_dir():
            continue
        images = sorted(p for p in child.iterdir()
                        if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS)
        if images:
            sessions[child.name] = images
    return sessions


def build_dataset(src: Path, dst: Path, seed=42, allow_unlabeled=False) -> dict:
    """Validate + split + copy + emit COCO/YOLO + manifest. Returns the manifest."""
    src, dst = Path(src), Path(dst)
    sessions = discover_sessions(src)
    split_map = split_sessions(sessions.keys(), seed=seed)
    session_to_split = {s: split for split, names in split_map.items() for s in names}

    errors = []
    counts = {split: {"images": 0, "boxes": 0, "background": 0}
              for split in ("train", "val", "test")}
    coco = {split: {"images": [], "annotations": [], "categories": [
        {"id": CLASS_ID + 1, "name": CLASS_NAME, "supercategory": "float"}]}
        for split in ("train", "val", "test")}

    for split in ("train", "val", "test"):
        (dst / "images" / split).mkdir(parents=True, exist_ok=True)
        (dst / "labels" / split).mkdir(parents=True, exist_ok=True)
        (dst / "annotations").mkdir(parents=True, exist_ok=True)

    for session, images in sorted(sessions.items()):
        split = session_to_split[session]
        for img_path in images:
            label_path = img_path.with_suffix(".txt")
            if label_path.exists():
                boxes, label_errors = validate_label_file(label_path)
                errors.extend(f"{session}/{e}" for e in label_errors)
            elif allow_unlabeled:
                boxes = []
            else:
                errors.append(f"{session}/{img_path.name}: missing label file")
                boxes = []
            try:
                img_w, img_h = image_size(img_path)
            except (ValueError, OSError) as exc:
                errors.append(f"{session}/{img_path.name}: {exc}")
                continue

            out_name = f"{session}__{img_path.name}"
            shutil.copy2(img_path, dst / "images" / split / out_name)
            label_out = dst / "labels" / split / f"{session}__{img_path.stem}.txt"
            label_out.write_text("".join(
                f"{cls} {cx:.6f} {cy:.6f} {w:.6f} {h:.6f}\n" for cls, cx, cy, w, h in boxes
            ))

            image_id = len(coco[split]["images"]) + 1
            coco[split]["images"].append({
                "id": image_id, "file_name": out_name, "width": img_w, "height": img_h,
            })
            for cls, cx, cy, w, h in boxes:
                x = round((cx - w / 2) * img_w, 2)
                y = round((cy - h / 2) * img_h, 2)
                bw = round(w * img_w, 2)
                bh = round(h * img_h, 2)
                coco[split]["annotations"].append({
                    "id": len(coco[split]["annotations"]) + 1,
                    "image_id": image_id,
                    "category_id": cls + 1,
                    "bbox": [x, y, bw, bh],
                    "area": round(bw * bh, 2),
                    "iscrowd": 0,
                })

            counts[split]["images"] += 1
            counts[split]["boxes"] += len(boxes)
            if not boxes:
                counts[split]["background"] += 1

    for split, payload in coco.items():
        (dst / "annotations" / f"instances_{split}.json").write_text(
            json.dumps(payload, indent=1))

    manifest = {
        "format": "yolo_txt+coco_json v1",
        "class": CLASS_NAME,
        "seed": seed,
        "allow_unlabeled": allow_unlabeled,
        "split_sessions": split_map,
        "counts": counts,
        "errors": errors,
    }
    (dst / "manifest.json").write_text(json.dumps(manifest, indent=1, sort_keys=True))
    return manifest


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--src", required=True, help="raw dataset: <session>/<img>+<label.txt> dirs")
    parser.add_argument("--dst", required=True, help="prepared output dataset root")
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--allow-unlabeled", action="store_true",
                        help="treat images without label file as background (default: error)")
    args = parser.parse_args(argv)

    manifest = build_dataset(args.src, args.dst, seed=args.seed,
                             allow_unlabeled=args.allow_unlabeled)
    for split, c in manifest["counts"].items():
        print(f"{split}: images={c['images']} boxes={c['boxes']} background={c['background']}")
    if manifest["errors"]:
        print(f"\n{len(manifest['errors'])} validation error(s):", file=sys.stderr)
        for err in manifest["errors"][:20]:
            print(f"  {err}", file=sys.stderr)
        print("Dataset written for inspection but INVALID — fix labels and re-run.",
              file=sys.stderr)
        return 1
    print(f"OK: dataset written to {args.dst} (manifest: {Path(args.dst) / 'manifest.json'})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
