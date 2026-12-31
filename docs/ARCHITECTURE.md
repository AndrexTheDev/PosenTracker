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
  Alpha-Beta-Motion-Modell mit Bewegungsgrenzen). Swap-in:
  OpenCV-`TrackerVit`/`TrackerNano` (Apache-2.0, ONNX) hinter dem
  `FloatTracker`-Interface implementieren — die restliche Pipeline
  (Analyzer, Processor, UI) bleibt unverändert.
- **Detektor (optional):** `FloatDetector`-Interface; Apache-2.0-Optionen
  YOLOX-Nano, NanoDet-Plus, PicoDet, RTMDet, RT-DETR, D-FINE via LiteRT.
  Standard ist `NoOpDetector` + Tap-Kalibrierung mit Lupe.
- **Processor:** `BiteSignalProcessor` — Medianfilter (Glare-Reject),
  globale Shake-Kompensation, gleitende Wellen-Baseline (Median),
  wellenadaptive Schwellen, Persistenz-Check, Klassifikation in
  `QUICK_DIP` / `LIFT` / `SINK_DISAPPEAR` / `LOST_TRACK`, Cooldown.
  Rein Kotlin, unit-testbar (`app/src/test`).

## Android 14-17 Betriebssicherheit

- **FGS `camera`:** Start nur aus sichtbarer Activity; Benachrichtigung
  vorab gebaut; `startForeground()` ohne I/O (5-s-Limit).
- **Thermal:** `OnThermalStatusChangedListener` + ADPF-Headroom
  (max. 1×/10 s, ein Thread). Stufen: LIGHT (0,85) → Hinweis/Overlays
  reduzieren; MODERATE (0,95) → FPS/Auflösung drosseln, Clips pausieren;
  SEVERE (>1,0) → Schutzmodus.

## Audio

SoundPool mit synthetisierten PCM-Pings (< 1 MB/Clip), `USAGE_ALARM`,
`OnLoadCompleteListener` abgewartet; TTS (DE); Vibration.
Ausbau-Pfad: AudioTrack (FastMixer) / AAudio (MMAP, API 27+).

## Daten

Room: `sessions`, `float_calibrations`, `bite_events` (inkl. Trace-JSON
+ Nutzer-Outcome), `catch_log`, `weather_cache`. Export als CSV/Backup
über die DAO-Schicht erweiterbar.

## Wetter

`WeatherRepository`: WeatherAPI.com / OpenWeatherMap über eigenen
Server-Proxy (Keys nie in der APK), 30-min-Cache (offline am Wasser),
Batch + exponentieller 429-Backoff. Biss-Score = transparente Heuristik.

## Bauen

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew lintDebug assembleRelease
./gradlew connectedDebugAndroidTest
```

Der Gradle-Wrapper (8.7, `gradle/wrapper/gradle-wrapper.jar`) ist eingecheckt.
GitHub Actions (`.github/workflows/android-ci.yml`) validiert jeden Push auf
einem Runner mit JDK 17 + Android SDK 35: JVM-Unit-Tests, Lint, Debug-/
Release-Build (R8) und ein instrumentierter Emulator-Smoke-Test (API 35).

Oder in Android Studio öffnen (AGP 8.5.2, JDK 17, compileSdk 35).
