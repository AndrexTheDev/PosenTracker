# Float detector — training tooling (Phase 2 prep)

Everything needed to go from own water recordings to a 1-class
(`float`) NanoDet-Plus model for LiteRT/ONNX deployment. The app itself
ships **no** detector yet — this folder is the offline pipeline.
Full rationale: [`docs/DETECTOR-DATASET.md`](../../docs/DETECTOR-DATASET.md).

## Layout

```
ml/float-detector/
  prepare_dataset.py        # stdlib-only: validate + session split + COCO/YOLO emit
  test_prepare_dataset.py   # unit tests (stdlib unittest)
  train.py                  # renders config, calls upstream NanoDet trainer
  export_model.py           # checkpoint -> ONNX -> (optional) TFLite INT8
  configs/nanodet_plus_float.yml   # adapted from upstream (Apache-2.0)
  data/                     # raw + prepared datasets   (gitignored)
  weights/                  # pretrained + fine-tuned checkpoints (gitignored)
  runs/                     # rendered config, training logs, exports (gitignored)
  upstream/nanodet/         # your clone of RangiLyu/nanodet (gitignored)
```

## Stage 1 — collect + annotate (manual)

1. Record sessions with the app's *Video test* mode / QA sessions
   (see `docs/QA-DEVICE-TESTS.md`): varied distance (10/25/40 m),
   light (overcast, glare, dusk), wave states; include hard negatives
   (empty water, glint, birds, other floats/buoys).
2a. **In-app bootstrap (recommended):** in the app's *Video test*, run
   the analysis with your calibration, then tap
   „Als Datensatz exportieren (Frames + Labels)“. It writes a session
   (JPG every ≈0.33 s + YOLO labels from the tracker + `session.json`)
   to `Android/data/de.posentracker.app/files/float-dataset/<session>/`
   — copy that folder to `data/raw/<session>/`. Tracker boxes are a
   starting point: review/correct them in CVAT (step 3), especially
   empty-label background frames.
2b. Or extract frames manually (2–5 fps is enough; deduplicate
   near-identical frames):
   ```bash
   ffmpeg -i session.mp4 -vf fps=3 data/raw/<session>/img_%05d.jpg
   ```
3. Annotate in [CVAT](https://www.cvat.ai): one class `float`, tight box
   around the visible float. Export **YOLO 1.1** per session, unzip into
   `data/raw/<session>/` so each image sits next to its `.txt` label.
   Empty `.txt` = background (hard negative) — keep those!

## Stage 2 — prepare dataset (stdlib only, no GPU)

```bash
python3 ml/float-detector/prepare_dataset.py \
    --src ml/float-detector/data/raw \
    --dst ml/float-detector/data/float_v1 \
    --seed 42
```

Validates every label, splits **by session** (never frames of one
recording across sets → no leakage), emits YOLO layout +
COCO JSON (`annotations/instances_{train,val,test}.json`) + `manifest.json`.
Targets for v1: ≥ 1.500 images, ≥ 3 sessions per split ideally,
several hundred positive instances in train.

Unit tests: `python3 -m unittest discover -s ml/float-detector -v`
(also run in CI via `.github/workflows/ml-tooling-ci.yml`).

## Stage 3 — fine-tune (needs PyTorch + GPU recommended)

```bash
git clone https://github.com/RangiLyu/nanodet ml/float-detector/upstream/nanodet
pip install -r ml/float-detector/upstream/nanodet/requirements.txt
# download COCO-pretrained nanodet-plus-m_416 checkpoint (upstream README)
# into ml/float-detector/weights/

python3 ml/float-detector/train.py \
    --data ml/float-detector/data/float_v1 \
    --weights ml/float-detector/weights/nanodet-plus-m_416.pth
```

Checkpoints/logs land in `runs/nanodet_plus_float/` (upstream `save_dir`
wiring). Watch val mAP; 120 epochs cosine is the default fine-tune
recipe in `configs/nanodet_plus_float.yml` — adjust LR/epochs there,
not in the wrapper.

## Stage 4 — export (ONNX → TFLite INT8)

```bash
python3 ml/float-detector/export_model.py \
    --weights ml/float-detector/runs/nanodet_plus_float/<best>.pth \
    --dataset ml/float-detector/data/float_v1 \
    --to-tflite
```

ONNX via upstream `tools/export_onnx.py`. Then **verify the exported model** against the prepared dataset
(reference decoder = pure-Python mirror of the app's Kotlin
`NanoDetDecode`; reports Precision/Recall@IoU 0.5):

```bash
pip install onnxruntime numpy opencv-python   # training machine only
python3 ml/float-detector/verify_export.py \
    --model ml/float-detector/runs/export/nanodet_plus_float.onnx \
    --dataset ml/float-detector/data/float_v1 \
    --split val --out ml/float-detector/runs/export/verify_val.json
python3 ml/float-detector/verify_export.py --self-test   # stdlib-only decoder cross-check
``` TFLite conversion needs
`pip install onnx2tf tensorflow` additionally; INT8 quantization uses
the calibration list generated under `runs/export/calibration_images.txt`
(standard `tf.lite.RepresentativeDataset` recipe — keep the script's
printed guidance). Verify exported model size (INT8 target ≤ ~2 MB)
and run the evaluation gates in `docs/DETECTOR-DATASET.md` §8 before
anything is bundled into the app.

Before anything is bundled into the app, follow the intake
checklist in [`MODEL_INTAKE.md`](MODEL_INTAKE.md) (file checks, hash,
BOM entry, QA §J).

## Versioning

- Dataset versions are directories: `data/float_v1`, `float_v2`, …
  (images never enter git; `manifest.json` + configs are the record).
- Model files get SHA-256 recorded in `docs/LICENSE-BOM.md` before any
  bundling decision; training code/configs are versioned here.
