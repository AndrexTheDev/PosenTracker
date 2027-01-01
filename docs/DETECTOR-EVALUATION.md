# Detector-/Tracker-Swap-in: Evaluierung

> Entscheidungsgrundlage für einen späteren Austausch des Trackers bzw.
> die Ergänzung eines Detektors. Stand: 31.12.2026.
>
> **Phase 1 (umgesetzt):** OpenCV 4.12.0 + NanoTrack-v2 als optionales
> Tracker-Backend hinter `FloatTracker` (Setting „NanoTrack (OpenCV)“,
> Standard weiter Template; Template-Fallback bei jedem Fehler).
> 16-KB-Ausrichtung der OpenCV-`.so`-Dateien ist verifiziert, CI-Gate
> vorhanden. Details: `tracking/OpenCvTracker.kt`,
> `docs/LICENSE-BOM.md`, `docs/QA-DEVICE-TESTS.md` §A.
>
> **Phase 2 (in Vorbereitung):** Detektor-Datenpipeline —
> [`docs/DETECTOR-DATASET.md`](DETECTOR-DATASET.md) (Playbook) und
> [`ml/float-detector/`](../ml/float-detector/README.md) (Prep-Tooling
> mit Session-Split, NanoDet-Plus-Config, Train-/Export-Wrapper).
> `FloatDetector` bleibt bis zur Modell-Fertigstellung `NoOpDetector`.
>
> **Phase 2b (Runtime-Plumbing umgesetzt, kein Modell gebündelt):**
> NanoDet-Dekoder (pure Kotlin-Logik, gegen Upstream-`_forward_onnx`
> verifiziert + unit-getestet), OpenCV-DNN-Detektor hinter
> `FloatDetector` (keine neue Dependency — OpenCV ist für NanoTrack
> bereits an Bord), Relock-Hook im `FrameAnalyzer` (nur nach ≥ 3
> Lost-Frames, gedrosselt ≤ 2 Hz, Score ≥ 0,5) und Setting
> „NanoDet (OpenCV)“ (Standard: Aus). Ohne gebündeltes
> `float_det.onnx` fällt die Factory auf `NoOpDetector` zurück —
> Verhalten bis zur Modelllieferung unverändert.
>
> Vor jedem Bundling eines Artefakts ist die Lizenzprüfung in
> `docs/LICENSE-BOM.md` zu wiederholen.

## 1. Ausgangslage & Anforderungen

- **Aktueller Stand:** `TemplateKalmanTracker` (NCC + Alpha-Beta +
  Flat-Template-SSD-Fallback) hinter `FloatTracker`
  (`init(frame, cx, cy, w, h)` / `update(frame)`); `NoOpDetector` hinter
  `FloatDetector.detect(frame)` — der Nutzer tippt die Pose zur
  Kalibrierung an (mit Lupe).
- **Kernproblem für Detektoren:** Eine Angelpose ist **keine COCO-Klasse**.
  Alle unten bewerteten Modelle sind auf COCO vortrainiert und würden eine
  Pose nicht erkennen. Ein Detektor braucht daher zwingend ein
  **eigen-trainiertes 1-Klassen-Modell** (Klasse „float“) auf eigenen
  Wasser-Aufnahmen — datenschutz-/lizenzseitig sauber (eigenes Material),
  aber mit Annotations- und Trainingsaufwand.
- **Wozu ein Detektor?** (a) Auto-Find statt Tippen, (b) Re-Acquisition
  nach `LOST_TRACK`. Der Tracker selbst (Position über die Zeit) bleibt
  Aufgabe des Trackers, nicht des Detektors.
- **Input-Constraint:** `FloatDetector`/`FloatTracker` arbeiten auf
  Graustufen-Frames (`GrayFrame`, Y-Plane). Detektoren erwarten RGB →
  bei aktivem Detektor wäre entweder ein RGBA-Analyse-Output nötig
  (Pipeline-Umschaltung) oder eine Y→RGB-Konvertierung einer
  **verkleinerten Crop-Region mit ≤ 5 Hz** (außerhalb des Hot-Path).
- **Budget:** Analyse läuft mit 20–24 fps auf dem Analyse-Thread;
  Detektion darf das Thermal-/Fps-Budget nicht sprengen (daher nur
  ereignis-/verlustgetrieben, nie Vollrate).
- **Vertrieb:** Direkt-APK (kein Store). 16-KB-Seitengröße ist trotzdem
  relevant: Geräte mit 16-KB-Kernel (Android 15+, ARM64) laden
  4-KB-ausgerichtete `.so` nur über den Kompatibilitätspfad bzw. mit
  Warnung — wir fordern daher 16-KB-ausgerichtete Native-Artefakte,
  prüfbar mit Googles `check_elf_alignment.sh`.

## 2. Option A — Status quo (derzeit ausgeliefert)

| | |
| --- | --- |
| Tracker | `TemplateKalmanTracker`: NCC, Alpha-Beta-Motion, Flat-SSD-Fallback, JVM-getestet |
| Detektor | `NoOpDetector` (Tap-Kalibrierung) |
| Native Libs | keine → APK klein, 16-KB automatisch “konform”, kein JNI-Risiko |
| Schwächen | Template-Drift bei starker Lichtänderung; kein Auto-Find; Re-Acquisition nur per Neu-Tap |

**Fazit:** Für den Primärfluss (einmal antippen & tracken) fachlich
passend. Schwäche ist nicht die Genauigkeit im Normalbetrieb, sondern
Verlustfälle (LOST_TRACK) und Komfort (Auto-Find).

## 3. Option B — OpenCV Deep-Tracker (VitTrack / NanoTrack)

OpenCV enthält seit 4.9 DNN-basierte Single-Object-Tracker im
Hauptmodul: `TrackerVit` (VitTrack, „super lightweight“, **0,68 MiB**
ONNX) und `TrackerNano` (NanoTrack v2, Backbone+Head, **1,70 MiB** ONNX);
beide brauchen das DNN-Modul und externe ONNX-Dateien
[1](https://learnopencv.com/object-tracking-using-opencv-cpp-python/).
Die Score-Schwelle von VitTrack (Ablehnung bei niedrigem Tracking-Score)
kam mit 4.11 [1](https://learnopencv.com/object-tracking-using-opencv-cpp-python/).
Java-API-Klassen (`TrackerNano`, `TrackerVit`, Params) sind in den
OpenCV-Java-Docs gelistet [4](https://docs.opencv.org/4.13.0/javadoc/allclasses-index.html),
d. h. aus Kotlin ohne eigenes JNI nutzbar.

| Aspekt | Bewertung |
| --- | --- |
| Artefakt | `org.opencv:opencv` **4.12.0** von Maven Central (AAR seit 4.9.0 verfügbar) [1](https://github.com/opencv/opencv/releases); OpenCV 5.0.0 nur als „16kb-page-fix“-Archiv verwenden [1](https://github.com/opencv/opencv/releases) |
| 16 KB | 4.12.0-Maven-AAR ist für arm64-v8a/x86_64 auf 16384 B ausgerichtet (binär verifiziert) [5](https://github.com/bossbruno/bio_clock/pull/3); ≤4.11-AARs/SDK-Zips sind es nicht [2](https://github.com/opencv/opencv/issues/27024) |
| Lizenz Code | OpenCV: Apache-2.0 |
| Lizenz Modelle | VitTrack-ONNX aus dem OpenCV Model Zoo; NanoTrack-v2-ONNX aus SiamTrackers — **vor Bundling einzeln verifizieren** (Herkunfts-Repo + SHA-256 pinnen wie im OpenCV-Zoo üblich) |
| Größe | AAR groß (alle ABIs); pro ABI zweistellig MB `.so` → ABI-Splits/Filter nötig; Modelle nur 0,68–1,70 MiB als Assets |
| CPU-Kosten | DNN-Backend CPU (Referenz-Einstellung); Siamese-Tracker auf voller 720p-Frame ist zu viel → Update nur auf **ROI-Crop** um die Pose; Gray→BGR-Konvertierung des Crops einplanen (Modelle erwarten 3-Kanal-Input) |
| Integrationspunkt | `FloatTracker` — `init` lädt ONNX aus `assets/`, `update` auf Crop; Setting „Tracker: Template (Standard) / VitTrack (experimentell)“, Standard bleibt Template |
| Nutzen | Gelernte Features → robuster gegen Glitzern/Formwechsel; expliziter Tracking-Score für LOST_TRACK-Entscheidung |

**Verdict:** Realisierbar und der **Phase-1-Kandidat** — Mehrwert
messbar über `VideoTestAnalyzer` (LOST_TRACK-Rate auf eigenen Clips,
fps auf dem QA-Gerät) *vor* einer Default-Umschaltung.

## 4. Option C — Detektor via ONNX Runtime

| Aspekt | Bewertung |
| --- | --- |
| Runtime | `com.microsoft.onnxruntime:onnxruntime-android` (Maven Central, **MIT**), aktuell 1.32.0 [1](https://mvnrepository.com/artifact/com.microsoft.onnxruntime/onnxruntime-android) [2](https://central.sonatype.com/artifact/com.microsoft.onnxruntime/onnxruntime-android); zusätzlich eine größenoptimierte Mobile-Variante |
| Modelle (alle Apache-2.0, COCO) | **NanoDet-Plus-m**: 1,17 M Params, 320/416 px, INT8 ≈ 1,2 MB, ARM-Latenz ~12–20 ms [1](https://github.com/RangiLyu/nanodet); **PicoDet** (PP-PicoDet): Code **und** Gewichte Apache-2.0 [4](https://www.libreyolo.com/docs/models/picodet), ONNX-Export mit NMS außerhalb des Graphen [5](https://huggingface.co/inference4j/picodet-m); **YOLOX-Nano**: 0,91 M Params, 1,08 GFLOPs, 416 px [4](https://github.com/Megvii-BaseDetection/YOLOX) |
| Float-Tauglichkeit | Nur mit eigenem Fine-Tuning (1 Klasse) auf Wasser-Aufnahmen; INT8-Quantisierung für Größe/Latenz einplanen |
| Größe | Runtime-AAR zweistellig MB (alle ABIs) → ABI-Filter; Modell selbst klein (1–5 MB) |
| 16 KB | ORT-`.so`-Alignment je Version mit `check_elf_alignment.sh` verifizieren (Gate vor Integration) |
| Integrationspunkt | `FloatDetector` (RGB-Crop ≤5 Hz, nur bei Verlust/Nicht-Initialisierung); `Detection`-Mapping auf Sensor-Koordinaten |

**Verdict:** Gut dokumentiert & lizenzsauber, aber Runtime-Gewicht ist
der Preis. Als **Phase-2-Runtime-Kandidat** gleichrangig mit Option D —
Entscheidung erst im Spike (Größe/Latenz auf dem QA-Gerät messen).

## 5. Option D — Detektor via LiteRT (TensorFlow Lite)

| Aspekt | Bewertung |
| --- | --- |
| Runtime | `com.google.ai.edge.litert:litert` (Google Maven, **Apache-2.0**), aktuell 2.5.0; CompiledModel-API ist der moderne Weg, Interpreter im 2.x-Zweig CPU-only [1](https://mvnrepository.com/artifact/com.google.ai.edge.litert/litert/1.2.0) [3](https://developers.google.com/edge/litert/android); minSdk 24 (2.x) → unser minSdk 26 erfüllt |
| Task Library | `org.tensorflow:tensorflow-lite-task-vision` (bleibt unter dem TF-Namen): ObjectDetector erwartet Modelle **mit TFLite-Metadaten** (DetectionPostProcess, Label-Map) und **nur RGB-Input** [2](https://developers.google.com/edge/litert/libraries/task_library/object_detector) |
| Modelle | TFLite-Conversions der Kandidaten aus §4 (NanoDet-Plus/PicoDet/YOLOX-Nano) bzw. litert-torch-Pfad; wieder: **Fine-Tuning auf „float“ erforderlich** |
| Größe | Runtime deutlich kleiner als ONNX-Runtime-Vollbuild; GPU/NPU optional via CompiledModel (alle Ops GPU-kompatibel nötig — kein CPU-Fallback im Graphen) [LiteRT-Übersicht](https://developers.google.com/edge/litert/android) |
| Integrationspunkt | Wie Option C (`FloatDetector`, ≤5 Hz, RGB-Crop) |

**Verdict:** **Bevorzugte Detektor-Runtime für Phase 2** (Apache-2.0,
klein, aktive Entwicklung). Haken: Metadaten-Pflicht der Task-Library
erleichtert durch metadata-Pakete, verteuert aber das Modell-Packaging;
alternativ Interpreter/CompiledModel ohne Task-Layer (eigene Post-
Processing wie bei ONNX).

## 6. Verworfene Optionen

- **Ultralytics YOLOv5–v11:** AGPL-3.0-“Noscope” — kommerziell
  inkompatibel, **niemals bundeln** (siehe LICENSE-BOM).
- **CSRT/Boosting im Live-Pfad:** zu CPU-hungrig für 20–24 fps
  (Masterprompt-Vorgabe), zudem OpenCV-legacy-Oberfläche.
- **RT-DETR / D-FINE (Vollgrößen):** Genauigkeitsstark, aber
  Thermal-/Größenbudget für eine 1-Klassen-Re-Detection unverhältnismäßig.
- **COCO-Gewichte unverändert:** kein „float“-Konzept → nutzlos
  (falsche Positiv-Treffer auf Bojen/Vögel/Wellenkämme).

## 7. Empfehlung & Phasenplan

> **Status-Update (Phase-1-Spike umgesetzt):** Implementiert wurde
> **TrackerNano** statt VitTrack: Das VitTrack-ONNX liegt in
> `opencv_zoo` nur als Git-LFS-Objekt vor (in dieser Umgebung nicht
> ladbar), während die NanoTrack-v2-Modelle (SiamTrackers, Apache-2.0)
> direkt im Repo verfügbar waren (SHA-256 gepinnt, siehe
> `LICENSE-BOM.md`). OpenCV 4.12.0 kommt als Maven-AAR (16 KB
> verifiziert; zusätzlich Gate per `scripts/check_elf_alignment.py` in
> der CI), ABI-Filter `arm64-v8a`/`x86_64`. Default bleibt
> `TemplateKalmanTracker`; die A/B-Messung erfolgt über den
> „Mit Video testen"-Modus (QA-Protokoll §A).

1. **Phase 0 (jetzt):** Status quo behalten. Keine native Dependency.
2. **Phase 1 — VitTrack-A/B (nächster sinnvoller Schritt):**
   `org.opencv:opencv:4.12.0` als optionale Dependency hinter
   Build-Feature-Flag bzw. Setting; `TrackerVit`-Adapter hinter
   `FloatTracker` (ROI-Crop, Gray→BGR nur auf dem Crop); Modell-ONNX
   (0,68 MiB) als Asset mit gepinnter SHA-256; **Akzeptanzkriterien**:
   16-KB-Check grün, fps-Einbruch auf dem QA-Mittelklassegerät < 10 %,
   LOST_TRACK-Rate auf den Video-Test-Clips (QA-Protokoll §A/E) nicht
   schlechter als Template, APK-Größe mit ABI-Filter im Budget.
   Lizenz der Modelldatei vor dem Merge in `LICENSE-BOM.md` eintragen.
3. **Phase 2 — Float-Detektor für Re-Acquisition (optional, später):**
   Eigenes 1-Klassen-Modell auf Wasser-Aufnahmen trainieren
   (NanoDet-Plus-m INT8 als Ausgangsarchitektur, ≈1,2 MB), Runtime per
   Spike-Entscheidung LiteRT (bevorzugt) vs. ONNX Runtime Mobile;
   Integration in `FloatDetector` mit RGB-Crop ≤ 5 Hz nur im
   Verlustzustand. **Akzeptanzkriterien:** Falsch-Positiv-Rate auf
   QA-Clips (Wellen/Sonne) unter der manuellen Tap-Quote, keine
   Thermal-Verschlechterung im 60-Min-Soak.
4. **Vor jedem Bundling:** Lizenz-Audit (Code **und** Gewichte getrennt)
   in `docs/LICENSE-BOM.md` aktualisieren; 16-KB-Alignment der
   ausgelieferten APK per Skript in der CI prüfen, sobald eine native
   Dependency drin ist.

## Quellen

- OpenCV-Releases (Maven-AAR ab 4.9.0; 5.0.0 mit 16kb-page-fix):
  https://github.com/opencv/opencv/releases
- OpenCV 16-KB-Alignment (4.11 betroffen, Fix für 4.12):
  https://github.com/opencv/opencv/issues/27024
- 4.12.0-Maven-AAR binär auf 16 KB verifiziert:
  https://github.com/bossbruno/bio_clock/pull/3
- OpenCV-Tracker (NanoTrack/VitTrack, Modellgrößen, DNN-Backend):
  https://learnopencv.com/object-tracking-using-opencv-cpp-python/
- OpenCV-Java-API (TrackerNano/TrackerVit):
  https://docs.opencv.org/4.13.0/javadoc/allclasses-index.html
- ONNX Runtime Android (MIT, Versionen):
  https://central.sonatype.com/artifact/com.microsoft.onnxruntime/onnxruntime-android
- LiteRT Android (Versionen, CompiledModel, minSdk):
  https://developers.google.com/edge/litert/android
- LiteRT Task Library ObjectDetector (Metadaten-/RGB-Pflicht):
  https://developers.google.com/edge/litert/libraries/task_library/object_detector
- NanoDet-Plus (Apache-2.0, Größen/Latenzen):
  https://github.com/RangiLyu/nanodet
- PicoDet (Code + Gewichte Apache-2.0):
  https://www.libreyolo.com/docs/models/picodet
- YOLOX-Nano/Tiny (Apache-2.0, Params/FLOPs):
  https://github.com/Megvii-BaseDetection/YOLOX
