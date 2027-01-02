# PosenTracker

Offline-fähige Android-App zur **optischen Live-Überwachung von Angelposen
per Smartphone-Kamera** — mit Echtzeit-Bissalarmen, lokalem Fangbuch,
„Mit Video testen“-Modus (inkl. Datensatz-Export fürs Modelltraining)
und optionaler Wetter-/Biss-Prognose.

## Features

- **Kamerabasiertes Posen-Tracking** (CameraX + Camera2Interop):
  Teleobjektiv-Sperre, Exposure-Lock gegen Sonnenglitzern, entkoppelte
  Vorschau-/Analyse-Pipelines, Zero-Allocation-Hot-Path.
- **Zwei Tracker-Backends** (in den Einstellungen wählbar):
  dependency-freies Template+Kalman (Standard) oder OpenCV NanoTrack
  (lernbasiert, experimentell) mit automatischem Fallback aufs Template.
- **Robuste Biss-Erkennung:** Wellen-Baseline, Glare-Filter,
  Shake-Kompensation; klassifizierte Events (Dip, Lift, Versunken,
  Tracking verloren) mit Empfindlichkeits-Presets.
- **Low-Latency-Alarme:** SoundPool + TTS („Dip“, „Lift“, „Pose weg“) +
  Vibration, geroutet über den Alarm-Kanal.
- **Optionale Ereignis-Clips:** kurze lokale MP4-Clips um Biss-Events
  (opt-in, ohne Ton, Auto-Löschung nach 7 Tagen; pausiert bei Hitze).
- **Android 14-17-sicher:** Camera-Foreground-Service (5-s-Compliance),
  Thermal-Management via PowerManager/ADPF mit Stufen-Drosselung.
- **„Mit Video testen“:** dieselbe Tracking-Logik auf lokalen
  Gewässeraufnahmen — vollständig offline; die Analyse kopiert kein
  Video. Optionaler **Datensatz-Export**: Frames + YOLO-Labels aus dem
  Tracking als Trainingsdaten-Bootstrap (Phase 2, s. u.).
- **Detektor-Plumbing (Phase 2b, inaktiv ohne Modell):** NanoDet-Dekoder
  + OpenCV-DNN-Detektor hinter `FloatDetector` mit Relock nach
  Signalverlust sind verdrahtet, aber es ist noch kein trainiertes
  Modell gebündelt — ohne Modell bleibt das Verhalten wie bei „Aus“.
- **Offline-First:** Fangbuch + Wetter-Cache lokal (Room), kein Account,
  keine Cloud. Fangbuch als CSV exportierbar — Spots bleiben privat.
- **Lizenzsicher:** nur Apache-2.0-Komponenten (kein Ultralytics/AGPL);
  Wetter-API-Keys bleiben außerhalb der APK (eigener Server-Proxy).

## ML-Datenpipeline (Phase 2, offline)

Eigene Wasser-Aufnahmen → Datensatz-Export in der App (oder ffmpeg) →
CVAT-Annotation → Session-Split-Prep (`prepare_dataset.py`) →
NanoDet-Plus-Fine-Tuning → ONNX-Export → Verifikation
(`verify_export.py`, Precision/Recall@IoU 0.5). Rekapitulation der
Phasen und Gates: [Detector-Evaluierung](docs/DETECTOR-EVALUATION.md),
[Playbook](docs/DETECTOR-DATASET.md), [Tooling](ml/float-detector/README.md).

## Bauen

Voraussetzungen: JDK 17, Android SDK (compileSdk 35).

```bash
./gradlew assembleDebug                       # Debug-APK bauen
./gradlew testDebugUnitTest                   # JVM-Unit-Tests (54)
./gradlew lintDebug assembleRelease           # Lint + Release-Build (R8)
./gradlew connectedDebugAndroidTest           # Instrumented Smoke-Test (Emulator/Gerät)
python3 -m unittest discover -s ml/float-detector -v   # ML-Tooling-Tests (13, stdlib-only)
```

Die App wird **nicht** im Play Store veröffentlicht — Verteilung als
signierte APK direkt (GitHub Releases per Tag `v*` inkl. `SHA256SUMS.txt`
zur Integritätsprüfung, oder lokal gebaut; Details: `docs/RELEASE.md`).

Der Gradle-Wrapper (8.7) ist im Repo eingecheckt. GitHub Actions
(`android-ci.yml`) validiert jeden Push auf JDK 17 **und** 21: Unit-Tests,
Lint, Debug-/Release-Build (R8), Manifest-Check, 16-KB-Ausrichtungs-Gate
für native Libs und Emulator-Smoke-Test (API 35). Eigene Workflows:
`ml-tooling-ci.yml` und `weather-proxy-ci.yml` (Python-Tests),
`release.yml` (signierte Release-APK mit `apksigner`-Prüfung und
Prüfsummen).

Oder Projekt in Android Studio öffnen (AGP 8.5.2).

## Doku

- [Architektur](docs/ARCHITECTURE.md) — Pipeline, Tracking, FGS, Thermal, Audio
- [Lizenz-BOM](docs/LICENSE-BOM.md) — Apache-2.0-Stack, AGPL-Ausschlüsse, Wetter-Lizenzen
- [Detector-Evaluierung](docs/DETECTOR-EVALUATION.md) — Swap-in-Optionen (OpenCV/LiteRT/ONNX), Lizenzen, Phasenplan
- [Float-Detektor-Datenpipeline](docs/DETECTOR-DATASET.md) — Aufnahme-/Annotierungs-Playbook, Session-Split, Evaluations-Gates
- [ML-Tooling](ml/float-detector/README.md) — Prep-Skripte, NanoDet-Config, Train-/Export-/Verify-Wrapper
- [Release & Verteilung](docs/RELEASE.md) — APK-Signierung, GitHub-Releases, Integritätsprüfung
- [Datenschutzerklärung](docs/PRIVACY-POLICY.md) — lokal-first Datenverarbeitung (Transparenz)
- [Wetter-Proxy-Spezifikation](docs/WEATHER-PROXY.md) — Endpunkt-Vertrag für den eigenen Server-Proxy
- [Wetter-Proxy (Server)](server/weather-proxy/README.md) — Referenzimplementierung (Python-stdlib, mit Tests)
- [Geräte-QA-Protokoll](docs/QA-DEVICE-TESTS.md) — Thermal-Soak, FPS, FGS- und Feature-Checks auf echter Hardware
- [Release-Keystore-Skript](scripts/create-release-keystore.sh) — Signaturschlüssel lokal erzeugen (niemals committen)

## Ehrliches Erwartungsmanagement

Wellengang, Sonnenglitzern und Kamerawackeln können Fehlalarme oder
verpasste Signale verursachen. Der Erkennungs-Score bildet ein
Bewegungsmuster ab — keinen garantierten Biss. Teste deine Montage
zuerst im „Video-Test“-Modus mit eigenen Gewässeraufnahmen.
