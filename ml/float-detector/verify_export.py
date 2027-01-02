#!/usr/bin/env python3
"""Verify an exported NanoDet-Plus float ONNX model against a prepared dataset.

Runs the model (ONNX Runtime, CPU) on a split of a prepared dataset
(from prepare_dataset.py), decodes with the reference decoder below —
a pure-Python mirror of the app's Kotlin `NanoDetDecode`, itself verified
against upstream `nanodet_plus_head._forward_onnx` — and reports
precision/recall at IoU 0.5 against the YOLO ground truth.

The decoder and metrics are stdlib-only (unit-tested in CI); only the
inference path needs numpy + onnxruntime (+ opencv or Pillow for images),
i.e. the training machine:

    pip install onnxruntime numpy opencv-python   # or pillow

Usage:
    python3 verify_export.py --self-test
    python3 verify_export.py --model runs/export/nanodet_plus_float.onnx \
        --dataset data/float_v1 --split val --out runs/export/verify_val.json
"""

import argparse
import json
import math
import sys
from pathlib import Path

INPUT_SIZE = 416
STRIDES = [8, 16, 32, 64]
REG_MAX = 7
MEAN = [103.53, 116.28, 123.675]  # BGR order, from the training config
STD = [57.375, 57.12, 58.395]
ROW_LEN = 1 + 4 * (REG_MAX + 1)  # 33: 1 class score + 4 sides x 8 bins


# ---------------------------------------------------------------------------
# Pure decoder (mirrors NanoDetDecode.kt) — no numpy required.
# A detection is a dict: {x, y, w, h (center+size, frame px), score}.
# ---------------------------------------------------------------------------

def expected_anchors(input_size=INPUT_SIZE, strides=STRIDES):
    return sum(math.ceil(input_size / s) ** 2 for s in strides)


def _softmax_distance(logits):
    """Integral layer: softmax-weighted bin index (numerically stable)."""
    m = max(logits)
    exps = [math.exp(v - m) for v in logits]
    total = sum(exps)
    if total <= 0:
        return 0.0
    return sum(e * i for i, e in enumerate(exps)) / total


def iou(a, b):
    ax1, ay1, ax2, ay2 = a["x"] - a["w"] / 2, a["y"] - a["h"] / 2, a["x"] + a["w"] / 2, a["y"] + a["h"] / 2
    bx1, by1, bx2, by2 = b["x"] - b["w"] / 2, b["y"] - b["h"] / 2, b["x"] + b["w"] / 2, b["y"] + b["h"] / 2
    iw = max(0.0, min(ax2, bx2) - max(ax1, bx1))
    ih = max(0.0, min(ay2, by2) - max(ay1, by1))
    inter = iw * ih
    union = a["w"] * a["h"] + b["w"] * b["h"] - inter
    return inter / union if union > 0 else 0.0


def nms(dets, iou_thr=0.6, max_det=20):
    kept = []
    for d in sorted(dets, key=lambda d: -d["score"]):
        if len(kept) >= max_det:
            break
        if all(iou(k, d) <= iou_thr for k in kept):
            kept.append(d)
    return kept


def decode(output, frame_w, frame_h, score_thr=0.35, iou_thr=0.6, max_det=20,
           input_size=INPUT_SIZE, strides=STRIDES, reg_max=REG_MAX):
    """Flat exported tensor -> detections in frame pixels (center format)."""
    if frame_w <= 0 or frame_h <= 0:
        return []
    bins = reg_max + 1
    row_len = 1 + 4 * bins
    if len(output) < expected_anchors(input_size, strides) * row_len:
        return []
    scale_x = frame_w / input_size
    scale_y = frame_h / input_size
    candidates = []
    anchor = 0
    for stride in strides:
        f = math.ceil(input_size / stride)
        for row in range(f):
            for col in range(f):
                base = anchor * row_len
                anchor += 1
                score = output[base]
                if not (score >= score_thr):  # also rejects NaN
                    continue
                cx, cy = col * stride, row * stride
                dists = [
                    _softmax_distance(output[base + 1 + s * bins: base + 1 + (s + 1) * bins]) * stride
                    for s in range(4)
                ]
                x1 = min(max(cx - dists[0], 0.0), float(input_size))
                y1 = min(max(cy - dists[1], 0.0), float(input_size))
                x2 = min(max(cx + dists[2], 0.0), float(input_size))
                y2 = min(max(cy + dists[3], 0.0), float(input_size))
                if x2 <= x1 or y2 <= y1:
                    continue
                candidates.append({
                    "x": (x1 + x2) / 2 * scale_x,
                    "y": (y1 + y2) / 2 * scale_y,
                    "w": (x2 - x1) * scale_x,
                    "h": (y2 - y1) * scale_y,
                    "score": min(max(score, 0.0), 1.0),
                })
    return nms(candidates, iou_thr, max_det)


def evaluate(dets_by_image, gt_by_image, iou_thr=0.5):
    """Greedy score-ordered matching -> TP/FP/FN + precision/recall."""
    tp = fp = fn = 0
    for name, dets in dets_by_image.items():
        gts = list(gt_by_image.get(name, []))
        matched = set()
        for d in sorted(dets, key=lambda d: -d["score"]):
            best_i, best_v = None, 0.0
            for i, g in enumerate(gts):
                if i in matched:
                    continue
                v = iou(d, g)
                if v > best_v:
                    best_i, best_v = i, v
            if best_i is not None and best_v >= iou_thr:
                matched.add(best_i)
                tp += 1
            else:
                fp += 1
        fn += len(gts) - len(matched)
    precision = tp / (tp + fp) if (tp + fp) else 0.0
    recall = tp / (tp + fn) if (tp + fn) else 0.0
    return {"tp": tp, "fp": fp, "fn": fn, "precision": precision, "recall": recall}


def yolo_gt(label_path, img_w, img_h):
    """Ground-truth boxes (center px) from a YOLO label file."""
    boxes = []
    for line in Path(label_path).read_text().splitlines():
        parts = line.split()
        if len(parts) != 5:
            continue
        _, cx, cy, w, h = (float(v) for v in parts)
        boxes.append({"x": cx * img_w, "y": cy * img_h, "w": w * img_w, "h": h * img_h, "score": 1.0})
    return boxes


# ---------------------------------------------------------------------------
# Self-test: same synthetic expectations as the Kotlin NanoDetDecodeTest.
# ---------------------------------------------------------------------------

def _tensor_with_anchor(anchor_index, score, bins4):
    out = [0.0] * (expected_anchors() * ROW_LEN)
    base = anchor_index * ROW_LEN
    out[base] = score
    for side in range(4):
        out[base + 1 + side * 8 + bins4[side]] = 10.0
    return out


def self_test():
    # Stride-8 level, row 10 col 20 -> anchor 540, prior (160, 80);
    # distances 2/1/2/3 cells -> 416-space box (144,72)-(176,104).
    dets = decode(_tensor_with_anchor(540, 0.9, [2, 1, 2, 3]), 832, 416)
    assert len(dets) == 1, dets
    d = dets[0]
    assert abs(d["x"] - 320) < 0.5 and abs(d["y"] - 88) < 0.5, d
    assert abs(d["w"] - 64) < 0.5 and abs(d["h"] - 32) < 0.5, d
    # First stride-64 anchor clamps at the corner.
    dets = decode(_tensor_with_anchor(3549, 0.8, [1, 1, 1, 1]), 416, 416)
    assert len(dets) == 1 and abs(dets[0]["x"] - 32) < 0.5 and abs(dets[0]["w"] - 64) < 0.5, dets
    # Below-threshold and short tensors yield nothing.
    assert decode(_tensor_with_anchor(540, 0.2, [2, 1, 2, 3]), 416, 416) == []
    assert decode([0.0] * 10, 416, 416) == []
    print("self-test OK: decoder matches the Kotlin reference values")
    return True


# ---------------------------------------------------------------------------
# Inference path (training machine): numpy + onnxruntime + cv2/PIL.
# ---------------------------------------------------------------------------

def _load_bgr(path):
    import numpy as np
    try:
        import cv2
        img = cv2.imread(str(path), cv2.IMREAD_COLOR)
        if img is None:
            raise ValueError(f"cv2 could not read {path}")
        return img
    except ImportError:
        from PIL import Image
        rgb = np.asarray(Image.open(path).convert("RGB"))
        return rgb[:, :, ::-1].copy()  # RGB -> BGR


def _preprocess(bgr):
    import numpy as np
    try:
        import cv2
        img = cv2.resize(bgr, (INPUT_SIZE, INPUT_SIZE), interpolation=cv2.INTER_LINEAR)
    except ImportError:
        from PIL import Image
        img = np.asarray(Image.fromarray(bgr[:, :, ::-1]).resize((INPUT_SIZE, INPUT_SIZE)))
        img = img[:, :, ::-1]
    x = img.astype(np.float32)
    for c in range(3):
        x[:, :, c] = (x[:, :, c] - MEAN[c]) / STD[c]
    return np.ascontiguousarray(x.transpose(2, 0, 1)[None])


def verify(model_path, dataset_root, split="val", limit=None, score_thr=0.35):
    import onnxruntime as ort

    dataset_root = Path(dataset_root)
    img_dir = dataset_root / "images" / split
    label_dir = dataset_root / "labels" / split
    if not img_dir.is_dir():
        raise SystemExit(f"error: {img_dir} not found — is {dataset_root} a prepared dataset?")
    images = sorted(p for p in img_dir.iterdir()
                    if p.suffix.lower() in (".jpg", ".jpeg", ".png", ".bmp", ".webp"))
    if limit:
        images = images[:limit]

    session = ort.InferenceSession(str(model_path), providers=["CPUExecutionProvider"])
    dets_by_image, gt_by_image, per_image = {}, {}, []
    for img_path in images:
        bgr = _load_bgr(img_path)
        frame_h, frame_w = int(bgr.shape[0]), int(bgr.shape[1])
        output = session.run(None, {"data": _preprocess(bgr)})[0]
        flat = output.ravel().tolist()
        dets = decode(flat, frame_w, frame_h, score_thr=score_thr)
        label_path = label_dir / (img_path.stem + ".txt")
        gts = yolo_gt(label_path, frame_w, frame_h) if label_path.exists() else []
        dets_by_image[img_path.name] = dets
        gt_by_image[img_path.name] = gts
        per_image.append({"file": img_path.name, "detections": dets, "ground_truth": len(gts)})

    metrics = evaluate(dets_by_image, gt_by_image)
    return {
        "model": str(model_path),
        "dataset": str(dataset_root),
        "split": split,
        "score_threshold": score_thr,
        "images": len(images),
        "metrics_iou50": metrics,
        "per_image": per_image,
    }, metrics


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--model", help="exported NanoDet-Plus ONNX (float_det.onnx)")
    parser.add_argument("--dataset", help="prepared dataset root (prepare_dataset.py output)")
    parser.add_argument("--split", default="val", choices=("train", "val", "test"))
    parser.add_argument("--limit", type=int, default=None, help="max images to run")
    parser.add_argument("--score-thr", type=float, default=0.35)
    parser.add_argument("--out", help="write full JSON report here (default: stdout)")
    parser.add_argument("--self-test", action="store_true",
                        help="decoder cross-check only (no deps, no model)")
    args = parser.parse_args(argv)

    if args.self_test:
        return 0 if self_test() else 1
    if not args.model or not args.dataset:
        parser.error("--model and --dataset are required (or use --self-test)")
    try:
        report, metrics = verify(args.model, args.dataset, args.split,
                                 limit=args.limit, score_thr=args.score_thr)
    except ImportError as exc:
        print(f"error: missing dependency ({exc}). Install with:\n"
              "  pip install onnxruntime numpy opencv-python", file=sys.stderr)
        return 2
    text = json.dumps(report, indent=1)
    if args.out:
        Path(args.out).parent.mkdir(parents=True, exist_ok=True)
        Path(args.out).write_text(text)
    print(f"images={report['images']}  TP={metrics['tp']} FP={metrics['fp']} FN={metrics['fn']}  "
          f"P={metrics['precision']:.3f} R={metrics['recall']:.3f} @IoU0.5 thr={args.score_thr}")
    if not args.out:
        print(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
