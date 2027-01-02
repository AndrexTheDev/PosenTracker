float_det.onnx lands in this directory once a trained 1-class float
model passes the verify gates (ml/float-detector/verify_export.py,
docs/DETECTOR-DATASET.md §8). Intake process: ml/float-detector/MODEL_INTAKE.md.
Until then DetectorFactory falls back to NoOpDetector — this README
is not a model and is never loaded by the app.
