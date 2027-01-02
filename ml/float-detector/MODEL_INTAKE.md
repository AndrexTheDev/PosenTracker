# Modell-Intake: vom verifizierten Export zum gebündelten Asset

Checkliste für den Moment, in dem ein trainiertes Float-Modell in die
App kommt (`app/src/main/assets/nanodet/float_det.onnx`). Die App ist
darauf vorbereitet: `DetectorFactory` kopiert die Datei beim ersten
Gebrauch nach `cacheDir/nanodet/` und fällt bei jedem Fehler auf
`NoOpDetector` zurück — ein fehlendes oder defektes Modell ist
wirkungsneutral, nie ein Absturz. Setting-Standard bleibt trotzdem
`none`, bis die Geräte-QA (§J) mit dem Modell durch ist.

## Voraussetzungen (alle müssen vorliegen)

- [ ] Exportiertes ONNX aus `export_model.py` (Upstream-Exporter,
      Opset 11) — nicht irgendein Zwischenstand aus dem Training.
- [ ] `verify_export.py`-Report auf **val + test** des Dataset-Splits
      mit bestandenen §8-Gates aus `docs/DETECTOR-DATASET.md`
      (Precision/Recall-Korridor, FP-Raten auf Hard Negatives geprüft).
- [ ] Trainings-Provenienz notiert: Dataset-Version + `manifest.json`,
      gerenderte Config (`runs/rendered_config.yml`), Checkpoint-Name.

## Datei-Checks vor dem Kopieren

- [ ] Dateiname exakt `float_det.onnx`.
- [ ] Input `data`: float32 `[1, 3, 416, 416]`; Output `[1, 3598, 33]`
      (1 Klasse) — passt zu `NanoDetDecode` (Strides 8/16/32/64, reg_max 7).
- [ ] Größe plausibel: FP32 ≈ 4,7 MB erwartet. INT8/dynamic-quant
      **nicht** als Default: erst nach Geräte-Test (OpenCV-DNN-Support
      je nach Op) und erneutem Verify-Lauf in Betracht ziehen.
- [ ] `sha256sum float_det.onnx` berechnet und notiert.

## Intake-Schritte

1. Datei nach `app/src/main/assets/nanodet/float_det.onnx` kopieren.
2. **`verify_export.py` auf exakt dieser Datei erneut laufen lassen**
   (gleicher SHA-256 wie die verifizierte) — nie ein anderes Build
   verifizieren als das gebündelte.
3. BOM-Eintrag in `docs/LICENSE-BOM.md` nach Muster:

   ```markdown
   | NanoDet-Plus-m float (1 Klasse, 416px) | <FP32-Größe> | Apache-2.0 (Code/Gewichte); Trainingsdaten: eigene Aufnahmen (Dataset float_v<N>, Manifest im ML-Repo) | sha256:<hash> · verifiziert mit verify_export.py (P/R@IoU0.5 test: …) · Intake <Datum> |
   ```

4. Doku-Status nachziehen: `docs/DETECTOR-EVALUATION.md` (Phase-2b →
   „Modell gebündelt, QA offen“), ggf. `QA-DEVICE-TESTS.md` §J.
5. PR mit: Modelldatei + BOM + Doku in einem Schritt; PR-Body nennt
   APK-Größen-Delta und die Verify-Metriken.
6. **Geräte-QA §J mit Modell**: Setting „NanoDet (OpenCV)“ → Pose
   verdecken/Verlust erzwingen → Relock-Verhalten + FPS prüfen.
   Erst danach Setting-Default in einem Folge-PR auf `nanodet`
   diskutieren (vorher bleibt `none` der sichere Vertrauensanker).

## Rollback

Asset-Datei löschen (Commit revertieren) genügt: Die Factory findet
kein Modell mehr und liefert `NoOpDetector` — App-Verhalten wie
„Aus“, ohne Codeänderung. Settings bleiben unverändert.
