#!/usr/bin/env python3
"""Fine-tune NanoDet-Plus on the prepared float dataset (thin wrapper).

Renders configs/nanodet_plus_float.yml (path tokens -> absolute paths,
optional pretrained checkpoint, epoch override) into runs/ and invokes
the upstream NanoDet trainer. This script never trains anything itself.

Prerequisites (training machine only — dataset prep is stdlib-only):
  git clone https://github.com/RangiLyu/nanodet ml/float-detector/upstream/nanodet
  pip install -r ml/float-detector/upstream/nanodet/requirements.txt
  Download the COCO-pretrained nanodet-plus-m_416 checkpoint (upstream
  README) into ml/float-detector/weights/.

Usage:
  python3 train.py --data data/float_v1 --weights weights/nanodet-plus-m_416.pth
  python3 train.py --data data/float_v1 --dry-run
"""

import argparse
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
CONFIG_TEMPLATE = HERE / "configs" / "nanodet_plus_float.yml"


def render_config(template: Path, data_root: Path, save_dir: Path,
                  weights: Path | None, epochs: int | None) -> Path:
    text = template.read_text()
    text = text.replace("__DATASET_ROOT__", str(data_root.resolve()))
    text = text.replace("__SAVE_DIR__", str(save_dir.resolve()))
    if weights is not None:
        text = text.replace("# load_model: __PRETRAINED_WEIGHTS__",
                            f"load_model: {weights.resolve()}")
    if epochs is not None:
        text = text.replace("total_epochs: 120", f"total_epochs: {epochs}")
        text = text.replace("T_max: 120", f"T_max: {epochs}")
    out = HERE / "runs" / "rendered_config.yml"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(text)
    return out


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--data", required=True,
                        help="prepared dataset root (from prepare_dataset.py)")
    parser.add_argument("--weights", default=None,
                        help="optional COCO-pretrained checkpoint for fine-tuning")
    parser.add_argument("--epochs", type=int, default=None,
                        help="override total_epochs (default: config value 120)")
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--nanodet-root",
                        default=str(HERE / "upstream" / "nanodet"),
                        help="cloned RangiLyu/nanodet checkout")
    parser.add_argument("--dry-run", action="store_true",
                        help="render config and print the command, do not train")
    args = parser.parse_args(argv)

    data_root = Path(args.data)
    if not (data_root / "annotations" / "instances_train.json").exists():
        print(f"error: {data_root} does not look like a prepared dataset "
              f"(missing annotations/instances_train.json). Run prepare_dataset.py first.",
              file=sys.stderr)
        return 2
    nanodet_root = Path(args.nanodet_root)
    trainer = nanodet_root / "tools" / "train.py"
    if not trainer.exists():
        print(f"error: upstream trainer not found at {trainer}. Clone RangiLyu/nanodet "
              f"to {nanodet_root} (see README).", file=sys.stderr)
        return 2

    weights = Path(args.weights) if args.weights else None
    if weights is not None and not weights.exists():
        print(f"error: weights not found: {weights}", file=sys.stderr)
        return 2

    rendered = render_config(CONFIG_TEMPLATE, data_root,
                             HERE / "runs" / "nanodet_plus_float", weights, args.epochs)
    cmd = [sys.executable, str(trainer), str(rendered), "--seed", str(args.seed)]
    print("Rendered config:", rendered)
    print("Command:", " ".join(cmd))
    if args.dry_run:
        print("(dry-run — not executing)")
        return 0
    return subprocess.run(cmd, cwd=nanodet_root).returncode


if __name__ == "__main__":
    sys.exit(main())
