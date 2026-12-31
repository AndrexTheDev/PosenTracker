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
- **Android 14-17-sicher:** Camera-Foreground-Service (5-s-Compliance),
  Thermal-Management via PowerManager/ADPF mit Stufen-Drosselung.
- **„Mit Video testen“:** dieselbe Tracking-Logik auf lokalen
  Gewässeraufnahmen — ohne Videokopien, vollständig offline.
- **Offline-First:** Fangbuch + Wetter-Cache lokal (Room), kein Account,
  keine Cloud. Spots bleiben privat.
- **Kommerziell lizenzsicher:** nur Apache-2.0-Komponenten
  (kein Ultralytics/AGPL), Wetter-APIs mit kommerziellem Free-Tier
  (WeatherAPI.com / OpenWeatherMap) über eigenen Server-Proxy.

## Bauen

Voraussetzungen: JDK 17, Android SDK (compileSdk 35).

```bash
# Gradle-Wrapper einmalig erzeugen (falls gradlew fehlt):
gradle wrapper --gradle-version 8.7

./gradlew assembleDebug     # APK bauen
./gradlew test              # Unit-Tests (Biss-Logik, Tracker, Thermal)
```

Oder Projekt in Android Studio öffnen (AGP 8.5.2).

## Doku

- [Architektur](docs/ARCHITECTURE.md) — Pipeline, Tracking, FGS, Thermal, Audio
- [Lizenz-BOM](docs/LICENSE-BOM.md) — Apache-2.0-Stack, AGPL-Ausschlüsse, Wetter-Lizenzen
- [Play-Store-Checkliste](docs/PLAY-STORE-CHECKLIST.md) — FGS-Deklaration, Data Safety, Attribution

## Ehrliches Erwartungsmanagement

Wellengang, Sonnenglitzern und Kamerawackeln können Fehlalarme oder
verpasste Signale verursachen. Der Erkennungs-Score bildet ein
Bewegungsmuster ab — keinen garantierten Biss. Teste deine Montage
zuerst im „Video-Test“-Modus mit eigenen Gewässeraufnahmen.
