# License Bill of Materials (Commercial-Safe)

Stand: Dezember 2026. Alle Komponenten sind für ein kommerzielles
Android-Produkt (Werbung / Einmalkauf / Abo) freigegeben.

## Eingesetzte Komponenten

| Komponente | Version | Lizenz | Verwendung |
|---|---|---|---|
| Android Gradle Plugin | 8.5.2 | Apache-2.0 | Build |
| Kotlin | 2.0.20 | Apache-2.0 | Sprache |
| AndroidX Core / Lifecycle / Activity | 1.13.1 / 2.8.6 / 1.9.3 | Apache-2.0 | Basis |
| Jetpack Compose BOM + Material3 | 2024.09.03 | Apache-2.0 | UI |
| CameraX (core/camera2/lifecycle/view) | 1.4.0 | Apache-2.0 | Kamera |
| Room | 2.6.1 | Apache-2.0 | Offline-DB |
| DataStore Preferences | 1.1.1 | Apache-2.0 | Einstellungen |
| OkHttp | 4.12.0 | Apache-2.0 | Wetter-API |
| kotlinx-coroutines | 1.8.1 | Apache-2.0 | Async |
| JUnit 4 | 4.13.2 | EPL-1.0 | Tests |
| Eigener Code (`de.posentracker.app`) | 1.0.0 | Proprietär (alle Rechte vorbehalten) | App |

## Ausdrücklich ausgeschlossen (AGPL-3.0-Falle)

| Komponente | Lizenz | Warum ausgeschlossen |
|---|---|---|
| Ultralytics YOLOv5/v7/v8/v11 (Code + Gewichte) | AGPL-3.0 / Enterprise | Copyleft-Pflichten bei geschlossener kommerzieller Software / Cloud-SaaS ohne Enterprise-Vertrag |
| Ältere OpenCV-Zweige (< 4.5.0) | BSD (alt) / gemischt | Veraltete Lizenzlage; nur ≥ 4.5.0 verwenden |

## Erlaubte Swap-ins (Apache-2.0, optional)

| Komponente | Lizenz | Status in dieser Codebase |
|---|---|---|
| OpenCV ≥ 4.5.0 (bevorzugt 4.10+/5.x, u. a. wegen TrackerVit-Fixes #30170/#30394) | Apache-2.0 | Optional: `TrackerVit`/`TrackerNano` hinter `FloatTracker`-Interface (siehe ARCHITECTURE.md). Standard: dependency-freier `TemplateKalmanTracker` |
| YOLOX-Nano/Tiny, NanoDet-Plus, PicoDet, RTMDet, RT-DETR, D-FINE | Apache-2.0 | Optional: hinter `FloatDetector`-Interface (Auto-Find/Re-Lock). Standard: `NoOpDetector` (Tap-Kalibrierung) |
| LiteRT / Google AI Edge | Apache-2.0 (Wrapper/LiteRT-LM) | Edge-Runtime für Detektoren. Exakte SDK-Distributions-Lizenz + Modell-/Datensatzlizenzen vor Release separat auditieren |

## Wetter-APIs (kommerziell lizenzsicher)

| Anbieter | Free-Tier | Kommerziell? | Status |
|---|---|---|---|
| WeatherAPI.com | 100.000 Calls/Monat | Ja (mit Attribution) | ✅ MVP-Standard |
| OpenWeatherMap | 60/Min., 1M/Monat (Weather API) | Ja (mit Attribution) | ✅ Alternative |
| Open-Meteo Free (`api.open-meteo.com`) | 10.000/Tag | **Nein — strikt nicht-kommerziell** | ❌ Nicht verwendet |
| Open-Meteo (`customer-api.open-meteo.com`) | kostenpflichtig | Ja | Optional bei Budget |

## Pflichten vor Release

1. Exakte Lizenz der gewählten LiteRT-SDK-Distribution prüfen.
2. Modell- und Datensatzlizenzen getrennt vom Code auditieren.
3. Wetter-Attribution im Store-Listing + in der App anzeigen.
4. Keine API-Keys in der APK (Server-Proxy, siehe ARCHITECTURE.md).
