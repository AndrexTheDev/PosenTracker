# PosenTracker

Offline-fähige Android-App zur **optischen Live-Überwachung von Angelposen
per Smartphone-Kamera** — mit Echtzeit-Bissalarmen, lokalem Fangbuch,
„Mit Video testen“-Modus und optionaler Wetter-/Biss-Prognose.

## Features

- **Kamerabasiertes Posen-Tracking** (CameraX + Camera2Interop):
  Teleobjektiv-Sperre, Exposure-Lock gegen Sonnenglitzern, entkoppelte
  Vorschau-/Analyse-Pipelines, Zero-Allocation-Hot-Path.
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
  Gewässeraufnahmen — ohne Videokopien, vollständig offline.
- **Offline-First:** Fangbuch + Wetter-Cache lokal (Room), kein Account,
  keine Cloud. Fangbuch als CSV exportierbar — Spots bleiben privat.
- **Lizenzsicher:** nur Apache-2.0-Komponenten (kein Ultralytics/AGPL);
  Wetter-API-Keys bleiben außerhalb der APK (eigener Server-Proxy).

## Bauen

Voraussetzungen: JDK 17, Android SDK (compileSdk 35).

```bash
./gradlew assembleDebug                       # Debug-APK bauen
./gradlew testDebugUnitTest                   # JVM-Unit-Tests (Biss-Logik, Tracker, Thermal)
./gradlew lintDebug assembleRelease           # Lint + Release-Build (R8)
./gradlew connectedDebugAndroidTest           # Instrumented Smoke-Test (Emulator/Gerät)
```

Die App wird **nicht** im Play Store veröffentlicht — Verteilung als
signierte APK (GitHub Releases per Tag `v*` oder lokal gebaut;
Details: `docs/RELEASE.md`).

Der Gradle-Wrapper (8.7) ist im Repo eingecheckt. Die GitHub-Actions-Pipeline
(`.github/workflows/android-ci.yml`) führt dieselben Schritte auf einem
GitHub-Runner mit JDK 17 + Android SDK 35 aus (Unit-Tests, Lint, Debug- und
Release-Build sowie Emulator-Smoke-Test).

Oder Projekt in Android Studio öffnen (AGP 8.5.2).

## Doku

- [Architektur](docs/ARCHITECTURE.md) — Pipeline, Tracking, FGS, Thermal, Audio
- [Lizenz-BOM](docs/LICENSE-BOM.md) — Apache-2.0-Stack, AGPL-Ausschlüsse, Wetter-Lizenzen
- [Detector-Evaluierung](docs/DETECTOR-EVALUATION.md) — Swap-in-Optionen (OpenCV/LiteRT/ONNX), Lizenzen, Phasenplan
- [Release & Verteilung](docs/RELEASE.md) — APK-Signierung, GitHub-Releases, FGS-/Datenschutz-Übersicht
- [Datenschutzerklärung](docs/PRIVACY-POLICY.md) — lokal-first Datenverarbeitung (Transparenz)
- [Wetter-Proxy-Spezifikation](docs/WEATHER-PROXY.md) — Endpunkt-Vertrag für den eigenen Server-Proxy
- [Wetter-Proxy (Server)](server/weather-proxy/README.md) — Referenzimplementierung (Python-stdlib, mit Tests)
- [Geräte-QA-Protokoll](docs/QA-DEVICE-TESTS.md) — Thermal-Soak, FPS und FGS-Verhalten auf echter Hardware
- [Release-Keystore-Skript](scripts/create-release-keystore.sh) — Signaturschlüssel lokal erzeugen (niemals committen)

## Ehrliches Erwartungsmanagement

Wellengang, Sonnenglitzern und Kamerawackeln können Fehlalarme oder
verpasste Signale verursachen. Der Erkennungs-Score bildet ein
Bewegungsmuster ab — keinen garantierten Biss. Teste deine Montage
zuerst im „Video-Test“-Modus mit eigenen Gewässeraufnahmen.
