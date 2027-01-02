"""Unit tests for verify_export.py decoder/metrics (stdlib only)."""

import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import verify_export as ve


def det(x, y, w, h, score):
    return {"x": x, "y": y, "w": w, "h": h, "score": score}


class DecodeTest(unittest.TestCase):
    def test_expected_anchors(self):
        self.assertEqual(3598, ve.expected_anchors())
        self.assertEqual(3598 * 33, ve.expected_anchors() * ve.ROW_LEN)

    def test_hot_anchor_matches_kotlin_reference(self):
        # Same synthetic case as NanoDetDecodeTest.kt (anchor 540, 832x416):
        # expect center (320, 88), size 64x32.
        dets = ve.decode(ve._tensor_with_anchor(540, 0.9, [2, 1, 2, 3]), 832, 416)
        self.assertEqual(1, len(dets))
        d = dets[0]
        self.assertAlmostEqual(320, d["x"], delta=0.5)
        self.assertAlmostEqual(88, d["y"], delta=0.5)
        self.assertAlmostEqual(64, d["w"], delta=0.5)
        self.assertAlmostEqual(32, d["h"], delta=0.5)

    def test_corner_clamp(self):
        dets = ve.decode(ve._tensor_with_anchor(3549, 0.8, [1, 1, 1, 1]), 416, 416)
        self.assertEqual(1, len(dets))
        self.assertAlmostEqual(32, dets[0]["x"], delta=0.5)
        self.assertAlmostEqual(64, dets[0]["w"], delta=0.5)

    def test_threshold_and_short_tensor(self):
        self.assertEqual([], ve.decode(ve._tensor_with_anchor(540, 0.2, [2, 1, 2, 3]), 416, 416))
        self.assertEqual([], ve.decode([0.0] * 10, 416, 416))
        self.assertEqual([], ve.decode(ve._tensor_with_anchor(540, float("nan"), [2, 1, 2, 3]), 416, 416))

    def test_nms(self):
        kept = ve.nms([det(104, 100, 40, 40, 0.8), det(300, 300, 40, 40, 0.7), det(100, 100, 40, 40, 0.9)])
        self.assertEqual([0.9, 0.7], [d["score"] for d in kept])

    def test_self_test(self):
        self.assertTrue(ve.self_test())


class EvaluateTest(unittest.TestCase):
    def test_matching_counts(self):
        dets = {
            "a": [det(100, 100, 40, 40, 0.9)],                  # matches GT
            "b": [det(10, 10, 20, 20, 0.8)],                    # no GT -> FP
            "c": [],                                            # GT missed -> FN
        }
        gts = {
            "a": [det(102, 100, 40, 40, 1.0)],
            "b": [],
            "c": [det(50, 50, 30, 30, 1.0)],
        }
        m = ve.evaluate(dets, gts)
        self.assertEqual((1, 1, 1), (m["tp"], m["fp"], m["fn"]))
        self.assertAlmostEqual(0.5, m["precision"])
        self.assertAlmostEqual(0.5, m["recall"])

    def test_yolo_gt_parsing(self):
        with tempfile.TemporaryDirectory() as tmp:
            label = Path(tmp) / "img.txt"
            label.write_text("0 0.5 0.25 0.2 0.1\n")
            boxes = ve.yolo_gt(label, 1000, 500)
            self.assertEqual(1, len(boxes))
            self.assertAlmostEqual(500, boxes[0]["x"])
            self.assertAlmostEqual(125, boxes[0]["y"])
            self.assertAlmostEqual(200, boxes[0]["w"])
            self.assertAlmostEqual(50, boxes[0]["h"])


if __name__ == "__main__":
    unittest.main()
