# Architektur

## Überblick

Offline-first Android-App (Kotlin, Compose, Room) zur optischen
Live-Überwachung von Angelposen. Kamera-Tracking, Alarme, Video-Analyse
und Fangbuch funktionieren ohne Internet und ohne Account.

```
┌──────────────────────────── UI (Compose) ────────────────────────────┐
│ Onboarding │ LiveTracking │ VideoTest │ CatchLog │ Settings          │
└──────┬───────────────┬──────────────┬──────────────┬──────────────────┘
       │               │              │              │
       ▼               ▼              ▼              ▼
┌─────────────┐ ┌──────────────┐ ┌────────────┐ ┌──────────────────┐
│CameraSession│ │FloatTracker  │ │VideoTest   │ │SettingsRepository│
│ (SharedFlow)│ │Service (FGS) │ │Analyzer    │ │(DataStore)       │
└──────┬──────┘ └──────┬───────┘ └─────┬──────┘ └──────────────────┘
       │               │               │
       │        ┌──────▼───────┐ ┌─────▼──────────────┐
       │        │CameraPipeline│ │TemplateKalmanTracker│
       │        │Manager       │ │+ BiteSignalProcessor│
       │        │(CameraX +    │ └────────────────────┘
       │        │ Camera2Interop)│
       │        └──────┬───────┘
       │               ▼
       │        ┌──────────────┐   ┌──────────────────┐
       └───────►│FrameAnalyzer │──►│LowLatencyAlert-  │
                │(Y-Plane,     │   │Engine (SoundPool │
                │ zero-alloc)  │   │ + TTS + Vibration)│
                └──────────────┘   └──────────────────┘
                        │
                        ▼
                ┌──────────────┐   ┌──────────────────┐
                │ThermalManager│   │WeatherRepository │
                │(ADPF)        │   │(Proxy, Cache,    │
                └──────────────┘   │ 429-Backoff)     │
                                   └──────────────────┘
```

## Kamerapipeline

- **Entkoppelt:** Vorschau bis 60 fps, Analyse asynchron ~20-24 fps
  (`STRATEGY_KEEP_ONLY_LATEST`).
- **Format:** `YUV_420_888`, nur Y-Plane (keine CPU-YUV→RGB-Konvertierung,
  die 8-15 ms/Frame kosten würde). Für künftige RGB-Detektoren:
  `RGBA_8888` und die hardwarebeschleunigte CameraX-Konvertierung nutzen.
- **Zero-Allocation:** Ein vorallokierter ByteArray-Puffer pro Session;
  Orientierung via `rotationDegrees`-Koordinatentransform statt
  CPU-Pixelrotation.
- **Teleobjektiv:** Physische Module via Camera2 enumeriert
  (`LensSelector`), Sperre via `CameraSelector.Builder.addCameraFilter()`.
  `setZoomRatio()` allein schaltet nicht zuverlässig um.
- **Anti-Glare:** EV via nativem `setExposureCompensationIndex()`;
  manuelles ISO/Verschlusszeit/AE-Sperre via `Camera2Interop`.

## Tracking & Biss-Erkennung

- **Tracker:** `TemplateKalmanTracker` (NCC-Template-Matching +
  Alpha-Beta-Motion-Modell mit Bewegungsgrenzen; Flat-Template-SSD-
  Fallback für einfarbige Posen ohne Template-Varianz). Optionales
  Backend: `OpenCvNanoTracker` (OpenCV 4.12 `TrackerNano`, Apache-2.0-
  Modelle aus SiamTrackers/NanoTrack v2) hinter demselben
  `FloatTracker`-Interface, per Einstellung `trackerBackend` wählbar
  (Standard: Template; Fehler → automatischer Template-Fallback).
  Updates laufen auf einem ROI-Crop (Gray→BGR nur auf dem Crop).
  Die restliche Pipeline (Analyzer, Processor, UI) bleibt unverändert.
  Details: `docs/DETECTOR-EVALUATION.md`.
- **Detektor (optional):** `FloatDetector`-Interface; Apache-2.0-Optionen
  YOLOX-Nano, NanoDet-Plus, PicoDet, RTMDet, RT-DETR, D-FINE via LiteRT.
  Standard ist `NoOpDetector` + Tap-Kalibrierung mit Lupe. Bewertung der
Swap-in-Optionen (OpenCV/LiteRT/ONNX, Lizenzen, 16 KB, Phasenplan):
`docs/DETECTOR-EVALUATION.md`.
- **Processor:** `BiteSignalProcessor` — Medianfilter (Glare-Reject),
  globale Shake-Kompensation, gleitende Wellen-Baseline (Median),
  wellenadaptive Schwellen, Persistenz-Check, Klassifikation in
  `QUICK_DIP` / `LIFT` / `SINK_DISAPPEAR` / `LOST_TRACK`, Cooldown.
  Rein Kotlin, unit-testbar (`app/src/test`).

## Ereignis-Clips (optional)

Mit der Einstellung `eventClipsEnabled` (Standard aus) zeichnet der
`EventClipRecorder` fortlaufend 5-s-Segmente (SD, ohne Tonspur) in den
app-internen Cache und hält die letzten 2 Segmente als Pre-Roll bereit.
Bei Dip/Lift/Versunken wird das laufende Segment sofort finalisiert,
3 s Post-Event aufgezeichnet und das Bundle (pre/event/post) nach
`Movies/PosenTracker` (MediaStore) veröffentlicht; interne Kopien
werden dann gelöscht, sonst nach 7 Tagen bereinigt. Bei Thermal
≥ MODERATE pausiert die Aufzeichnung (`ThermalPolicy.pauseClips`).
Dateinamen-/Ablagelogik ist pur in `EventClipFiles` gekapselt
(JVM-getestet); die Pipeline bindet den `VideoCapture`-Use-Case nur bei
aktivierter Einstellung und meldet Wechsel über
`onVideoCaptureChanged` an den Service.

## Android 14-17 Betriebssicherheit

- **FGS `camera`:** Start nur aus sichtbarer Activity; Benachrichtigung
  vorab gebaut; `startForeground()` ohne I/O (5-s-Limit).
- **Thermal:** `PowerManager.OnThermalStatusChangedListener` + ADPF-Headroom
  (max. 1×/10 s, ein Thread). Stufen: LIGHT (0,85) → Hinweis/Overlays
  reduzieren; MODERATE (0,95) → FPS/Auflösung drosseln, Clips pausieren;
  SEVERE (>1,0) → Schutzmodus.

## Audio

SoundPool mit zur Laufzeit synthetisierten WAV-Pings (< 1 MB/Clip), `USAGE_ALARM`,
`OnLoadCompleteListener` abgewartet; TTS (DE); Vibration.
Ausbau-Pfad: AudioTrack (FastMixer) / AAudio (MMAP, API 27+).

## Daten

Room: `sessions`, `float_calibrations`, `bite_events` (inkl. Trace-JSON
+ Nutzer-Outcome), `catch_log`, `weather_cache`. Fangbuch-Export als CSV
(RFC 4180) via SAF (`data/catchlog/CatchLogCsv`, Button im Fangbuch).
Android-Backup: Cloud-Backup für Datenbank/Datastore per
Data-Extraction-Rules ausgeschlossen (Gerät-zu-Gerät-Transfer erlaubt).

## Wetter

`WeatherRepository`: WeatherAPI.com / OpenWeatherMap über eigenen
Server-Proxy (Keys nie in der APK), 30-min-Cache (offline am Wasser),
Batch + exponentieller 429-Backoff. Biss-Score = transparente Heuristik.
UI-Verdrahtung: Wetter-/Biss-Score-Karte im Live-Screen (Auto-Laden +
Aktualisieren-Button), Standort via `DeviceLocation.lastKnown`
(Room-Cache-Fallback offline), Repository-Factory
`PosenTrackerApp.weatherRepository(settings)`. Referenz-Proxy:
`server/weather-proxy/` (Python-stdlib, Vertrag: `docs/WEATHER-PROXY.md`).

## ML-Float-Detektor (Phase 2, offline — nicht Teil der APK)

Die Detektor-Entwicklung ist eine Offline-Pipeline
(`ml/float-detector/`, Playbook `docs/DETECTOR-DATASET.md`): eigene
Wasser-Aufnahmen → Annotation (CVAT, 1 Klasse `float`) → Prep-Skript
(Session-Split, COCO/YOLO-Export, stdlib-only) → NanoDet-Plus-Fine-Tune →
ONNX/TFLite-INT8-Export. Detektor-seitig (Phase 2b) ist die Runtime bereits verdrahtet:
reiner NanoDet-Dekoder + OpenCV-DNN-Detektor hinter `FloatDetector`
mit Relock-Hook (nur nach Signalverlust) — gebündelt ist aber noch
**kein Modell**, die Factory fällt auf `NoOpDetector` zurück.
Tracker-seitig ist Phase 1 umgesetzt:
OpenCV 4.12.0 + NanoTrack-v2 als optionales Backend hinter
`FloatTracker` (Setting, Template-Fallback; Details
`docs/DETECTOR-EVALUATION.md`).

## Bauen

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew lintDebug assembleRelease
./gradlew connectedDebugAndroidTest
```

Der Gradle-Wrapper (8.7, `gradle/wrapper/gradle-wrapper.jar`) ist eingecheckt.
GitHub Actions (`.github/workflows/android-ci.yml`) validiert jeden Push auf
einem Runner mit Android SDK 35: JVM-Unit-Tests (54) auf JDK 17 **und** 21,
Lint (debug+release), Debug-/Release-APK (R8), APK-Manifest-Check
(`foregroundServiceType="camera"` + Kern-Permissions), 16-KB-ELF-Gate
(`scripts/check_elf_alignment.py`: alle nativen Libs auf 16-KB-Seiten
ausgerichtet) und ein instrumentierter Emulator-Smoke-Test (API 35).
Eigene Workflows: `weather-proxy-ci.yml` (17 Python-Tests bei
`server/**`-Änderungen), `ml-tooling-ci.yml` (Dataset-Prep-Tests bei
`ml/**`-Änderungen) und `release.yml` (signierte APK per Versionstag
`v*` als GitHub-Release inkl. `SHA256SUMS.txt` und `apksigner`-Prüfung
signierter Builds; Details: `docs/RELEASE.md`). Release-Builds nutzen
`app/proguard-rules.pro` mit expliziten OpenCV-Keep-Regeln (JNI).

Oder in Android Studio öffnen (AGP 8.5.2, JDK 17, compileSdk 35).
