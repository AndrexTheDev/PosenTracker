# Play-Store-Launch-Checkliste

> Repo-seitige Punkte sind erledigt bzw. in CI verifiziert (siehe unten).
> Punkte mit 🌐 werden in der Play Console / extern erledigt.

## 1. Foreground-Service-Deklaration (Android 14+, API 34) 🌐

Für `camera` in der Play Console hinterlegen (fertige Texte):

- **Functionality (EN paste-ready):**
  "PosenTracker performs live optical monitoring of a fishing float through
  the smartphone camera and raises an immediate audible/vibration alarm when
  the float moves (possible bite). The camera is used only during an active
  session that the user starts by tapping 'Start tracking' while the app is
  in the foreground."
- **User impact if stopped (EN paste-ready):**
  "If the foreground service is interrupted, live monitoring ends. The user
  sees a persistent notification while tracking is active, can stop tracking
  at any time, and is informed immediately if tracking is lost (e.g. thermal
  protection mode)."
- **Use Case:** In den vordefinierten Play-Use-Cases den Kamera-/Live-
  Überwachungs-Fall wählen, der zur Beschreibung oben passt.
- **Demo-Video (Pflicht-Link):** Drehbuch (60–90 s, echtes Gerät;
  vollständiges Shot-Drehbuch: `docs/DEMO-VIDEO-SCRIPT.md`):
  1. App öffnen → Zweck der Kamera im Onboarding, Berechtigung erteilen.
  2. Pose im Bild antippen (Kalibrierung mit Lupe), Tracking starten →
     Vordergrund-Benachrichtigung erscheint.
  3. Pose um wenige Pixel bewegen → Dip-Alarm (Ton + Vibration + TTS „Dip").
  4. Tracking stoppen → Benachrichtigung verschwindet.
  5. „Mit Video testen": lokale Gewässeraufnahme laden, Ereignisse + Kurve.

### Kamera-Berechtigungs-Deklaration 🌐

- [x] Prominent Disclosure vor der Berechtigungsanfrage (Onboarding-Text:
      Kamera nur für Live-Posen-Verfolgung; keine Speicherung/Übertragung)
- [ ] 🌐 Play-Console-Formular „Camera permission declaration" ausfüllen
      (Verweis auf dieselbe Zweckerklärung + Demo-Video)

## 2. Technische FGS-Compliance (implementiert + CI-verifiziert)

- [x] Manifest: `android:foregroundServiceType="camera"` +
      `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_CAMERA`
- [x] Start nur aus sichtbarer Activity / direkter Nutzerinteraktion
      (niemals Background / BOOT_COMPLETED)
- [x] Benachrichtigung in `onCreate` gebaut; `startForeground()` ohne
      Disk-/Netzwerk-I/O in `onStartCommand()` (5-s-Limit)
- [x] Kein Missbrauch von `dataSync`/`mediaProcessing` (6-h-Limit ab Android 15)
- [x] `POST_NOTIFICATIONS`-Laufzeitberechtigung (API 33+)
- [x] **CI-Manifest-Check:** Pipeline verifiziert per `aapt2`, dass die
      gebaute APK `foregroundServiceType="camera"` und alle Kern-
      Permissions enthält (`.github/workflows/android-ci.yml`)

## 3. Datenschutz / Data Safety 🌐 (Formular) + ✅ (App-Verhalten)

App-Verhalten (ehrlich, deckt sich mit `docs/PRIVACY-POLICY.md`):

- Kamera-Frames: nur live/on-device, **keine Speicherung, keine Übertragung**
- Fangbuch-GPS-Pin (präzise): **nur lokal**, Cloud-Backup per
  Data-Extraction-Rules ausgeschlossen (Gerät-zu-Gerät-Transfer erlaubt)
- Wetter: ungefähre Koordinaten → eigener Proxy → Wetterdienst
  (nur bei Nutzung der Prognosefunktion); Antwort 30 Min. lokal gecacht;
  keine Verknüpfung mit Identität, keine Werbung/Tracker
- Keine Accounts, keine verkauften Daten

🌐 Im Data-Safety-Formular entsprechend deklarieren:

| Datentyp | Erhoben | Weitergegeben | Zweck |
| --- | --- | --- | --- |
| Ungefährer Standort (Wetter) | Ja | Ja (Proxy → Wetterdienst) | App-Funktion |
| Präziser Standort (Fangbuch-Pin) | Ja | Nein | App-Funktion (lokal) |
| Fotos/Videos (Kamera/Video-Test) | Nein (nur on-device verarbeitet) | Nein | – |

- [x] Datenschutztext im Repo: `docs/PRIVACY-POLICY.md`
- [ ] 🌐 Privacy-Policy-URL veröffentlichen (z. B. GitHub Pages:
      Repo → Settings → Pages → Branch `main`, Ordner `/docs`,
      URL `https://andrexthedev.github.io/PosenTracker/PRIVACY-POLICY.html`
      bzw. die gerenderte Markdown-URL) und im Store-Listing eintragen
- [ ] 🌐 Data-Safety-Formular mit obiger Tabelle ausfüllen
      („Verschlüsselung bei Übertragung": Ja/HTTPS;
      „Löschung": lokal per App-Deinstallation/Daten löschen)

## 4. API-Attribution, Keys & Proxy

- [x] Attribution in der App (Einstellungen: WeatherAPI.com/OpenWeatherMap)
- [x] Client-seitig: Keys **nie** in der APK (nur Proxy; Direkt-Key nur Dev)
- [x] 429-Backoff + 30-min-Room-Cache per JVM-Test verifiziert
      (`WeatherRepositoryTest`, MockWebServer)
- [ ] 🌐 Referenz-Proxy deployen (Code bereit unter `server/weather-proxy/`,
     Vertrag: `docs/WEATHER-PROXY.md`):
      Rate-Limit, Upstream-Cache, Schlüssel nur serverseitig, HTTPS,
      Koordinaten nicht dauerhaft loggen
- [ ] 🌐 Provider-Tarif final bestätigen (WeatherAPI.com Free mit
      Attribution **oder** OpenWeatherMap mit Attribution; **niemals**
      Open-Meteo-Free-Endpunkt für kommerzielle Builds). Falls One Call 4.0:
      Tageslimit manuell auf 1.000 setzen.

## 5. Release-Build & Signing

- [x] CI baut `assembleDebug`, `assembleRelease` (R8/Shrink) und
      `bundleRelease` (AAB) auf JDK 17 **und** 21
- [x] Signing nur über Umgebungsvariablen (keine Secrets im Repo);
      ohne Keystore bleibt der Build unsigniert (CI-Artefakt)
- [ ] 🌐 Upload-Keystore erzeugen (Skript `scripts/create-upload-keystore.sh`,
     nur lokal ausführen — Keystore niemals committen!) und als CI-Secrets hinterlegen:
      `ANDROID_KEYSTORE_BASE64` (Base64 des Keystores),
      `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` (Default `upload`),
      `ANDROID_KEY_PASSWORD`
      (`keytool -genkeypair -keystore upload.keystore -alias upload -keyalg RSA
      -keysize 2048 -validity 10000`) und Play App Signing in der Console
      akzeptieren (Google verwahrt den finalen App-Signing-Key)
- [x] `targetSdk 35` (Play-Mindestvorgabe erfüllt)
- [x] 16-KB-Seitengröße: aktuell **kein Native Code** → konform;
      ⚠️ beim späteren OpenCV-Swap-in nur 16-KB-kompatible AARs verwenden

## 6. Store-Assets & QA

- [x] CI: JVM-Unit-Tests (20), Lint (debug+release), Emulator-Smoke-Test
      API 35 — alles grün (GitHub Actions)
- [ ] 🌐 App-Symbol (vorhanden: adaptiv), Screenshots (Live-Tracking,
      Video-Test, Fangbuch, Einstellungen/Nachtmodus)
- [ ] 🌐 Feature-Grafik + Kurzbeschreibung (inkl. ehrlichem
      Erwartungsmanagement: Wellen/Sonne/Kamerawackeln können Fehl- oder
      verpasste Alarme verursachen; Score = Bewegungsmuster-Hinweis)
- [ ] Mittelklasse-Gerätetests: 20–24 fps Analyse über 60+ Min.,
      Thermal-Stufen in der Sonne, Teleobjektiv-Sperre vs. Auto-Fallback
      (Protokoll: `docs/QA-DEVICE-TESTS.md`)
- [ ] „Mit Video testen" mit eigenen Gewässeraufnahmen (verschiedene
      Wellengänge/Lichtverhältnisse) gegenprüfen
- [x] Lizenz-Audit gepflegt: `docs/LICENSE-BOM.md` (Apache-2.0-Stack,
      keine AGPL-Komponenten, Wetter-Lizenzen getrennt dokumentiert)

## 7. Wetter-UI (erledigt)

- [x] `getForecast` ist in der UI verdrahtet: Wetter-/Biss-Score-Karte auf
      dem Live-Bildschirm (Auto-Laden beim Öffnen + „Aktualisieren"-Button),
      Standort via `DeviceLocation.lastKnown` (Room-Cache-Fallback offline,
      sauberer Zustand ohne Berechtigung/Fix), Repository-Factory
      `PosenTrackerApp.weatherRepository(settings)` (Provider/Proxy/Key aus
      den Einstellungen). Privacy-Policy beschreibt das Verhalten weiterhin
      zutreffend („wenn du die Prognose nutzt").
