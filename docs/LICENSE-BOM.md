# License Bill of Materials (Commercial-Safe)

Stand: Dezember 2026. Alle Komponenten sind lizenztechnisch unbedenklich
für einen kommerziellen Einsatz (keine Copyleft-Pflichten). Die Verteilung
erfolgt als Direkt-APK (siehe `docs/RELEASE.md`) — die kommerziell-sichere
Auswahl bleibt trotzdem Maßgabe.

## Eingesetzte Komponenten

| Komponente | Version | Lizenz | Verwendung |
|---|---|---|---|
| Android Gradle Plugin | 8.5.2 | Apache-2.0 | Build |
| Kotlin | 2.0.20 | Apache-2.0 | Sprache |
| AndroidX Core / Lifecycle / Activity | 1.13.1 / 2.8.6 / 1.9.3 | Apache-2.0 | Basis |
| Jetpack Compose BOM + Material3 | 2024.09.03 | Apache-2.0 | UI |
| CameraX (core/camera2/lifecycle/view/video) | 1.4.0 | Apache-2.0 | Kamera + Ereignis-Clips |
| OpenCV (Android-AAR, Maven Central) | 4.12.0 | Apache-2.0 | Optionales NanoTrack-Backend (16-KB-ausgerichtet, binär verifiziert) |
| NanoTrack-v2-ONNX-Modelle (SiamTrackers/NanoTrack) | v2 | Apache-2.0 | Assets für TrackerNano: Backbone (1.057 KB, sha256:530bdd0c…) + Head (726 KB, sha256:0d8c0637…) |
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
| OpenCV ≥ 4.5.0 (empfohlen 4.12.0 Maven-AAR, 16-KB-ausgerichtet; 5.0.0 nur als 16kb-page-fix-Archiv) | Apache-2.0 | Eingesetzt als optionales Backend (`OpenCvNanoTracker`, Setting `trackerBackend`, Standard: `TemplateKalmanTracker`). Details: `docs/DETECTOR-EVALUATION.md` |
| YOLOX-Nano/Tiny, NanoDet-Plus, PicoDet, RTMDet, RT-DETR, D-FINE | Apache-2.0 | Optional: hinter `FloatDetector`-Interface (Auto-Find/Re-Lock). Standard: `NoOpDetector` (Tap-Kalibrierung) |
| LiteRT / Google AI Edge | Apache-2.0 | Edge-Runtime für Detektoren (bevorzugte Phase-2-Option). Exakte SDK-Distributions-Lizenz + Modell-/Datensatzlizenzen vor Release separat auditieren |
| ONNX Runtime Android | MIT | Alternative Detektor-Runtime (Phase 2, Spike-Entscheidung vs. LiteRT). 16-KB-Alignment je Version vor Integration prüfen |
| OpenCV DNN (in OpenCV 4.12.0 enthalten — s. o.) | Apache-2.0 | Phase-2b-Detektor-Runtime hinter `FloatDetector` (kein neues Artefakt); NanoDet-Plus-Modell folgt separat mit Hash + Datenprovenienz |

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
3. Wetter-Attribution in der App anzeigen.
4. Keine API-Keys in der APK (Server-Proxy, siehe ARCHITECTURE.md).
