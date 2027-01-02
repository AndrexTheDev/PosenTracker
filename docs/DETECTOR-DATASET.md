# Float-Detektor: Datenpipeline (Phase 2)

Playbook + Tooling, um aus eigenen Wasser-Aufnahmen ein
1-Klassen-Detektormodell (`float`) zu erzeugen — Voraussetzung für jede
Detektor-Integration hinter `FloatDetector` (siehe
`docs/DETECTOR-EVALUATION.md`). Werkzeuge liegen in
[`ml/float-detector/`](../ml/float-detector/README.md) (Prep/Tests
stdlib-only und CI-geprüft; Training/Export auf der Trainingsmaschine).

## 1. Zielarchitektur

- **Modell:** NanoDet-Plus-m (416 px), fein-getunt von COCO-Gewichten auf
  die eine Klasse `float`, INT8-quantisiert (Ziel ≤ ~2 MB).
- **Runtime (Ziel):** LiteRT (Apache-2.0) — Entscheidung gegen ONNX
  Runtime erst nach Spike-Messung (Größe/Latenz auf dem QA-Gerät).
- **Einsatzprofil in der App:** nur bei fehlender/ungültiger
  Kalibrierung oder nach `LOST_TRACK`, ≤ 5 Hz auf einem RGB-Crop —
  nie im 20–24-fps-Hot-Path. Detektor liefert Hypothesen an den
  Tracker, ersetzt ihn nicht.

## 2. Datenquellen & Lizenz

- **Nur eigene Aufnahmen** (Video-Test-Sessions, QA-Läufe, Ereignis-Clips
  aus dem Feld): keine Fremdbilder, keine Web-Scrapes. Damit bleibt die
  Datenlizenz vollständig bei uns — kein Audit-Restrisiko wie bei
  COCO & Co. (deren Gewichte für das Konzept „Angelpose“ ohnehin nutzlos sind).
- **Personen-/Kennzeichen-Hygiene:** Aufnahmen nach Möglichkeit ohne
  erkennbare Personen/Unkenntlich machen oder betroffene Frames
  verwerfen. Trainingsdaten sind personenbezogene Daten im Sinne der
  DSGVO nur, wenn Personen erkennbar sind — im Zweifel vermeiden.
- Dataset-Bilder kommen **nie** ins Git (`ml/float-detector/data/`
  ist gitignored). Ins Repo gehören: `manifest.json` je Version,
  Configs, Code, Modell-Hashes (in `LICENSE-BOM.md`).

## 3. Aufnahme-Playbook

Pro „Session“ (eine zusammenhängende Aufnahme an einem Ort/Tag)
sammeln — Vielfalt schlägt Masse:

| Dimension | Ausprägungen |
| --- | --- |
| Entfernung Pose↔Kamera | ~10 m / 25 m / 40 m (Bändermaß) |
| Licht | bedeckt, Sonne/Gegenlicht (Glitzern), Dämmerung |
| Wasser | ruhiges Spiegelwasser, Kabbelig, Wellen mit Schaumkronen |
| Pose-Typ | Stielpose/Waggler, Wasserkugel, mit/ohne sichtbare Antenne |
| Hard Negatives | leeres Wasser, Blätter/Treibgut, Vögel, **andere** Bojen/Posen, Bootsränder, Angelruten-Spitzen |

- Aufnahme als Video (Video-Test-Modus der App nutzen), Frames mit
  `ffmpeg -vf fps=3` extrahieren, nahezu identische Frames verwerfen
  (zeitlicher Abstand statt Einzelbilder-Serien).
- **In-App-Bootstrap (empfohlen für v1):** Im Video-Test der App nach
  der Analyse „Als Datensatz exportieren“ tippen. Die App schreibt eine
  neue Session (`Android/data/de.posentracker.app/files/float-dataset/`)
  mit JPG-Frames (alle ≈ 0,33 s) + YOLO-Labels exakt im `raw/`-Format
  dieses Playbooks — die Boxen stammen vom Tracker und sind in CVAT zu
  prüfen/korrigieren (nicht-gefundene Frames haben ein leeres Label =
  Hintergrund-Kandidat, ebenfalls gegenprüfen!). `session.json` je
  Session dokumentiert Backend/Preset/Kalibrierung für die Provenienz.
- **Zielgrößen v1:** ≥ 1.500 Bilder gesamt, ≥ 3 Sessions auch in
  val/test (Split passiert per Session, s. §5), mehrere hundert
  positive Instanzen im Train-Split, dazu großzügig Hintergrund-Frames.

## 4. Annotation

- Werkzeug: CVAT (selbst gehostet oder Cloud), Projekt mit **einer**
  Klasse `float` (id 0).
- Box-Regeln: eng um die **sichtbare** Pose (inkl. Antenne, exkl.
  Schnur/Wasserreflex); verdeckte Pose → kein Label (Frame ggf. als
  Hintergrund verwerfen); mehrere Posen im Bild → alle labeln
  (Tracker verfolgt später eine davon).
- Export **YOLO 1.1** pro Session; `.txt` pro Bild danebenlegen
  (leer = Hintergrund/Hard-Negative — explizit behalten!).
- Gegenprobe: `prepare_dataset.py` validiert Klassen, Wertebereich
  (0,1] und Bildränder — Fehler werden als Liste ausgegeben und müssen
  vor dem Training behoben sein.

## 5. Vorbereitung (`prepare_dataset.py`)

```bash
python3 ml/float-detector/prepare_dataset.py \
  --src ml/float-detector/data/raw --dst ml/float-detector/data/float_v1 --seed 42
```

- **Group-Split nach Session** (~70/15/15 der Sessions, deterministisch
  per Seed): Frames derselben Aufnahme sind quasi-Duplikate — ein
  zufälliger Frame-Split würde die Val-Metriken wertlos machen.
- Output: YOLO-Layout (`images/` + `labels/` je Split, Dateinamen mit
  Session-Präfix) **und** COCO-JSON je Split (NanoDet-Trainingsformat),
  dazu `manifest.json` (Zählungen, Session-Zuordnung, Fehlerliste).
- Stdlib-only (eigene PNG/JPEG/GIF-Header-Parser für Bildmaße) —
  läuft überall, auch in der CI (Tests: `test_prepare_dataset.py`).

## 6. Training

- Basis: NanoDet-Plus-m_416, COCO-vortrainiert (Checkpoint aus dem
  Upstream-README), Fine-Tuning mit unserer Config
  (`ml/float-detector/configs/nanodet_plus_float.yml`: `num_classes: 1`,
  120 Epochen Cosine, LR 5e-4, Warmup 100 — Startwerte, an der
  Val-Kurve nachjustieren).
- Ablauf via `ml/float-detector/train.py` (rendert Pfade/Gewichte in die
  Config, ruft `tools/train.py` des Upstream-Clones auf).
  GPU empfohlen; auf CPU nur mit kleinen Epochenzahlen zur Pipeline-Probe.
- Augmentation: Upstream-Defaults (Scale/Stretch/Flip/Helligkeit/Kontrast)
  sind für Wasserszenen sinnvoll; **keine** Horizontal-Spiegelungs-
  Probleme (Pose ist rotationssymmetrisch genug). Rotation bewusst 0
  (Horizont ist ein starkes Signal — nicht weg-augmentieren).

## 7. Export

1. ONNX über Upstream `tools/export_onnx.py` (Wrapper: `export_model.py`).
2. Nach TFLite: `onnx2tf` → INT8-Quantisierung mit Kalibrierungsliste
   (≤ 200 Val-Bilder aus dem Prep-Schritt). Ergebnis: `.tflite` ≤ ~2 MB.
3. **Verifikation:** `verify_export.py` (Referenz-Dekoder = Spiegel des
   App-Kotlin-`NanoDetDecode`) auf das ONNX-Modell gegen val/test-Split
   laufen lassen → Precision/Recall@IoU 0.5 + FP-Zählung; die Gates in
   §8 müssen erfüllt sein, bevor gebündelt wird. `--self-test` prüft den
   Dekoder ohne Dependencies (läuft auch in der CI).
4. SHA-256 des exportierten Modells festhalten; erst danach BOM-Eintrag.
   Der eigentliche Einbau folgt der Checkliste
   [`ml/float-detector/MODEL_INTAKE.md`](../ml/float-detector/MODEL_INTAKE.md).

## 8. Evaluations-Gates (vor jeder App-Integration!)

Alle Gates auf **Held-out-Sessions** (test-Split + frische Feldclips):

- [ ] Precision/Recall@IoU 0.5 auf dem Test-Split dokumentiert
      (wird von `ml/float-detector/verify_export.py` berechnet)
      (Zielkorridor vor v1-Freeze festlegen, z. B. P ≥ 0,9 bei R ≥ 0,8
      für sichtbare Posen ab 10 m)
- [ ] Falsch-Positive auf Hard-Negative-Sessions (Wellen/Sonne/Vögel)
      gezählt und vertretbar — FP auf Wasserreflexen ist der
      Produkt-killer, nicht die Recall-Lücke
- [ ] Latenz auf dem QA-Mittelklassegerät gemessen (Budget: ≤ 5 Hz
      neben der Analyse, kein fps-Einbruch im Live-Tracking)
- [ ] Größenbudget: Modell ≤ ~2 MB, Runtime-Δ zur APK dokumentiert
- [ ] 16-KB-Check der finalen APK grün (CI-Gate existiert)
- [ ] `LICENSE-BOM.md` um Modell (Hash, Herkunft, Trainingsdaten-
      Provenienz „eigene Aufnahmen“) ergänzt; `FloatDetector`-
      Implementierung hinter Setting (Plumbing seit Phase 2b vorhanden;
      Standard bleibt `none` bzw. NoOp-Fallback)

## 9. Versionierung

- `data/float_v1`, `float_v2`, … — jede Version mit eigenem
  `manifest.json`; Trainings-Configs sind im Repo versioniert
  (Änderungen an Augmentation/LR sind Teil des Modells).
- Modellartefakte (`weights/`/`runs/`) bleiben lokal/gitignored; für
  Reproduzierbarkeit: Checkpoint-Hash + Config-Stand + Dataset-Manifest
  nebeneinander in der BOM dokumentieren, sobald ein Modell gebündelt wird.
