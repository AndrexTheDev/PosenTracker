"""Unit tests for prepare_dataset.py (stdlib only, synthetic fixtures)."""

import json
import struct
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import prepare_dataset as prep


def write_png(path: Path, width: int, height: int) -> None:
    """Minimal PNG header: signature + IHDR chunk (enough for image_size)."""
    path.parent.mkdir(parents=True, exist_ok=True)
    data = b"\x89PNG\r\n\x1a\n"
    data += struct.pack(">I", 13) + b"IHDR"
    data += struct.pack(">II", width, height) + b"\x08\x02\x00\x00\x00"
    data += b"\x00\x00\x00\x00"  # CRC placeholder (parser does not verify)
    path.write_bytes(data)


def write_gif(path: Path, width: int, height: int) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"GIF89a" + struct.pack("<HH", width, height) + b"\x00" * 16)


class ImageSizeTest(unittest.TestCase):
    def test_png_and_gif(self):
        with tempfile.TemporaryDirectory() as tmp:
            png = Path(tmp) / "a.png"
            gif = Path(tmp) / "b.gif"
            write_png(png, 640, 480)
            write_gif(gif, 320, 240)
            self.assertEqual((640, 480), prep.image_size(png))
            self.assertEqual((320, 240), prep.image_size(gif))


class SplitSessionsTest(unittest.TestCase):
    def test_group_integrity_and_determinism(self):
        names = [f"session_{i}" for i in range(8)]
        first = prep.split_sessions(names, seed=42)
        second = prep.split_sessions(names, seed=42)
        self.assertEqual(first, second)
        merged = first["train"] + first["val"] + first["test"]
        self.assertEqual(sorted(names), sorted(merged))  # union = all
        self.assertEqual(len(merged), len(set(merged)))  # no session in two splits
        self.assertTrue(first["val"] and first["test"] and first["train"])


class ValidateLabelTest(unittest.TestCase):
    def test_good_and_bad_lines(self):
        with tempfile.TemporaryDirectory() as tmp:
            good = Path(tmp) / "good.txt"
            good.write_text("0 0.5 0.5 0.2 0.4\n")
            boxes, errors = prep.validate_label_file(good)
            self.assertEqual([], errors)
            self.assertEqual(1, len(boxes))

            bad = Path(tmp) / "bad.txt"
            bad.write_text(
                "1 0.5 0.5 0.2 0.4\n"      # wrong class
                "0 1.5 0.5 0.2 0.4\n"      # cx out of range
                "0 0.5 0.5 0.2\n"          # too few values
                "0 0.1 0.5 0.4 0.4\n"      # box extends outside (cx-w/2 < 0)
            )
            boxes, errors = prep.validate_label_file(bad)
            self.assertEqual([], boxes)
            self.assertEqual(4, len(errors))


class BuildDatasetTest(unittest.TestCase):
    def _make_session(self, root: Path, name: str, boxes_per_image):
        sess = root / name
        for i, boxes in enumerate(boxes_per_image, 1):
            write_png(sess / f"img_{i}.png", 100, 50)
            (sess / f"img_{i}.txt").write_text(
                "".join(f"0 {cx} {cy} {w} {h}\n" for cx, cy, w, h in boxes))

    def test_end_to_end(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "raw"
            dst = Path(tmp) / "prepared"
            self._make_session(src, "lake_a", [[(0.5, 0.5, 0.2, 0.4)], []])
            self._make_session(src, "lake_b", [[(0.25, 0.5, 0.1, 0.2)]])
            self._make_session(src, "river_c", [[(0.5, 0.25, 0.3, 0.2)]])

            manifest = prep.build_dataset(src, dst, seed=7)
            self.assertEqual([], manifest["errors"])
            total_images = sum(c["images"] for c in manifest["counts"].values())
            total_boxes = sum(c["boxes"] for c in manifest["counts"].values())
            self.assertEqual(4, total_images)
            self.assertEqual(3, total_boxes)

            # COCO bbox conversion: 100x50 image, box (0.5,0.5,0.2,0.4)
            # -> x=(0.5-0.1)*100=40, y=(0.5-0.2)*50=15, w=20, h=20
            found = None
            for split in ("train", "val", "test"):
                coco_file = dst / "annotations" / f"instances_{split}.json"
                if not coco_file.exists():
                    continue
                coco = json.loads(coco_file.read_text())
                for ann in coco["annotations"]:
                    if ann["bbox"] == [40.0, 15.0, 20.0, 20.0]:
                        found = ann
            self.assertIsNotNone(found)
            self.assertTrue((dst / "manifest.json").exists())

    def test_unlabeled_strict_vs_allowed(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "raw"
            sess = src / "lake_a"
            write_png(sess / "img_1.png", 64, 64)  # no label file
            strict = prep.build_dataset(src, Path(tmp) / "strict")
            self.assertTrue(strict["errors"])
            allowed = prep.build_dataset(src, Path(tmp) / "allowed", allow_unlabeled=True)
            self.assertEqual([], allowed["errors"])
            backgrounds = sum(c["background"] for c in allowed["counts"].values())
            self.assertEqual(1, backgrounds)


if __name__ == "__main__":
    unittest.main()
