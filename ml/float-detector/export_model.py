#!/usr/bin/env python3
"""Export a fine-tuned checkpoint to ONNX, optionally onward to TFLite INT8.

Steps (thin wrappers around upstream tools — no model code lives here):
  1. ONNX:  <nanodet-root>/tools/export_onnx.py --cfg_path ... --model_path ...
  2. TFLite (optional, --to-tflite): onnx2tf converts ONNX -> SavedModel/TFLite;
     INT8 quantization then needs TensorFlow + a calibration image list
     (generated here from the prepared dataset's val split). If tensorflow
     is not installed the script prints the exact manual commands instead
     of failing cryptically.

Prerequisites for real runs: torch + upstream nanodet checkout (ONNX step);
onnx2tf + tensorflow (TFLite step). --dry-run only prints the plan.

Usage:
  python3 export_model.py --weights runs/nanodet_plus_float/best.pth --dry-run
  python3 export_model.py --weights ... --dataset data/float_v1 --to-tflite
"""

import argparse
import shutil
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent


def collect_calibration_list(dataset_root: Path, limit: int = 200) -> Path:
    """Write absolute paths of up to `limit` val images for INT8 calibration."""
    val_images = sorted((dataset_root / "images" / "val").glob("*"))
    val_images = [p for p in val_images if p.suffix.lower() in
                  (".jpg", ".jpeg", ".png", ".gif", ".bmp", ".webp")]
    out = HERE / "runs" / "export" / "calibration_images.txt"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("".join(f"{p.resolve()}\n" for p in val_images[:limit]))
    return out


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--weights", required=True, help="fine-tuned checkpoint (.pth)")
    parser.add_argument("--config", default=str(HERE / "configs" / "nanodet_plus_float.yml"),
                        help="training/export config (tokens are OK, arch only is read)")
    parser.add_argument("--nanodet-root", default=str(HERE / "upstream" / "nanodet"))
    parser.add_argument("--dataset", default=None,
                        help="prepared dataset root (for the calibration list)")
    parser.add_argument("--to-tflite", action="store_true",
                        help="also convert ONNX -> TFLite INT8 via onnx2tf + TensorFlow")
    parser.add_argument("--out-dir", default=str(HERE / "runs" / "export"))
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    onnx_path = out_dir / "nanodet_plus_float.onnx"

    export_tool = Path(args.nanodet_root) / "tools" / "export_onnx.py"
    onnx_cmd = [sys.executable, str(export_tool),
                "--cfg_path", str(Path(args.config).resolve()),
                "--model_path", str(Path(args.weights).resolve()),
                "--out_path", str(onnx_path)]
    print("ONNX export:", " ".join(onnx_cmd))
    if args.dry_run:
        print("(dry-run — not executing)")
        if args.to_tflite:
            print("TFLite (planned): onnx2tf -i", onnx_path, "-o", out_dir / "tflite")
            print("Then INT8-quantize with the calibration list (see README).")
        return 0
    if not export_tool.exists():
        print(f"error: upstream export tool not found at {export_tool} "
              f"(clone RangiLyu/nanodet to {args.nanodet_root}).", file=sys.stderr)
        return 2

    rc = subprocess.run(onnx_cmd, cwd=args.nanodet_root).returncode
    if rc != 0:
        print(f"error: ONNX export failed with exit code {rc}", file=sys.stderr)
        return rc
    print(f"ONNX written: {onnx_path} ({onnx_path.stat().st_size} bytes)")

    if args.to_tflite:
        if not shutil.which("onnx2tf"):
            print("error: onnx2tf not found. Install with: pip install onnx2tf tensorflow\n"
                  "Manual steps:\n"
                  f"  onnx2tf -i {onnx_path} -o {out_dir / 'tflite'}\n"
                  "  then INT8-quantize (see README §Export).", file=sys.stderr)
            return 2
        rc = subprocess.run(
            ["onnx2tf", "-i", str(onnx_path), "-o", str(out_dir / "tflite")]).returncode
        if rc != 0:
            return rc
        if args.dataset:
            calib = collect_calibration_list(Path(args.dataset))
            print(f"Calibration image list: {calib}")
            print("Next: INT8 quantization with TensorFlow (snippet in README).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
