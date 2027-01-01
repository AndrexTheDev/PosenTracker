# Release & Verteilung (APK, kein Play Store)

PosenTracker wird **nicht** im Play Store veröffentlicht. Die App wird als
signierte **APK** direkt verteilt: über GitHub Releases (automatisch per
Versionstag), als CI-Artefakt oder lokal gebaut. Installation per Sideload
(APK öffnen oder `adb install`).

## 1. Signieren (Pflicht für Updates)

Android installiert eine neue Version nur über eine bereits installierte App,
wenn **dieselbe Signatur** verwendet wird — sonst muss die App gelöscht und
neu installiert werden (alle lokalen Daten gehen verloren).

- Keystore einmalig lokal erzeugen (niemals committen, immer als Erstes
  verschlüsselt backupen):

  ```bash
  ./scripts/create-release-keystore.sh       # fragt Passwörter interaktiv ab
  ```

- Für den CI-Release-Workflow dieselbe Datei als GitHub-Secrets hinterlegen:

  ```bash
  base64 -w0 release-keystore.jks | gh secret set ANDROID_KEYSTORE_BASE64
  gh secret set ANDROID_KEYSTORE_PASSWORD
  gh secret set ANDROID_KEY_ALIAS            # Default: upload
  gh secret set ANDROID_KEY_PASSWORD
  ```

- Lokal signiert bauen:

  ```bash
  ANDROID_KEYSTORE_PATH=$PWD/release-keystore.jks \
  ANDROID_KEYSTORE_PASSWORD=... ANDROID_KEY_ALIAS=upload \
  ANDROID_KEY_PASSWORD=... ./gradlew assembleRelease
  # → app/build/outputs/apk/release/app-release.apk
  ```

  Lokal mit abweichender Version bauen: `-PappVersionName=1.2.3
  -PappVersionCode=10203` an den Gradle-Aufruf anhängen (siehe §2).

> ⚠️ Ohne Keystore baut Gradle eine **unsignierte** Release-APK, die sich
> nicht installieren lässt. Debug-APKs (`assembleDebug`) sind mit dem
> Debug-Schlüssel signiert und installierbar, eignen sich aber nicht als
> Update-Basis für Release-Builds (andere Signatur).

## 2. Release veröffentlichen

1. Änderungen nach `main` bringen (PR gemerged, CI auf `main` grün).
2. Versionstag setzen und pushen — der Tag ist die Versions-Wahrheit:
   `release.yml` leitet `versionName` aus dem Tag ab (`v1.2.3` → `1.2.3`)
   und `versionCode` als `MAJOR*10000 + MINOR*100 + PATCH` (→ `10203`),
   sodass Asset-Name, GitHub-Release und APK-Version nie
   auseinanderlaufen. Kein manuelles Bumpen in `app/build.gradle.kts`
   nötig (die Datei-Defaults `1.0.0`/`1` gelten nur für lokale
   Dev-Builds ohne Properties). Der Workflow baut die signierte APK
   und veröffentlicht sie als Asset einer GitHub-Release:

   ```bash
   git tag v1.1.0 && git push origin v1.1.0
   ```

   Alternativ manuell über Actions → „Release APK" (workflow_dispatch)
   auslösen; dann wird die APK nur als Workflow-Artefakt bereitgestellt.
3. APK aus der Release herunterladen und an Empfänger weitergeben
   (z. B. USB, Messenger, eigener Server). Kein Store-Listing nötig.

   Die Release enthält außerdem `SHA256SUMS.txt` mit dem SHA-256 der
   APK (Dateiname = Release-Asset). Integrität nach dem Download prüfen:

   ```bash
   sha256sum -c SHA256SUMS.txt   # APK + SHA256SUMS.txt im selben Ordner
   # Erwartete Ausgabe: PosenTracker-<Version>.apk: OK
   ```

   Wie der Build ist auch die Datei signatur-geprüft: `release.yml`
   verifiziert signierte APKs mit `apksigner verify` vor der
   Veröffentlichung (ohne Keystore-Secret wird der Schritt übersprungen
   und die APK bleibt unsigniert — dann greift nur die Prüfsumme).

## 3. Installieren & aktualisieren (Nutzer)

1. APK-Datei öffnen (einmalig „Unbekannte Quellen" für die Datei-App erlauben)
   oder per `adb install app-release.apk`.
   Die APK enthält nur 64-bit-native Libs (`arm64-v8a`, `x86_64`) —
   Installation auf 64-bit-Geräten (Praxis: alle aktuellen Geräte).
2. Updates: neue APK über die installierte App installieren — Nutzerdaten
   (Fangbuch, Einstellungen) bleiben erhalten, solange mit demselben
   Release-Keystore signiert wurde.

## 4. Android-OS-Vorgaben (technisch, vertriebsweg-unabhängig)

Diese Punkte verlangt Android selbst (API 34+) und sind implementiert +
per CI-Manifest-Check verifiziert:

- [x] Manifest: `android:foregroundServiceType="camera"` +
      `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_CAMERA`
- [x] Service-Start nur aus sichtbarer Activity / direkter Nutzerinteraktion
      (niemals Background / BOOT_COMPLETED)
- [x] Benachrichtigung wird in `onCreate` gebaut; `startForeground()` ohne
      Disk-/Netzwerk-I/O in `onStartCommand()` (5-s-Limit)
- [x] Kein Missbrauch von `dataSync`/`mediaProcessing` (6-h-Limit ab Android 15)
- [x] `POST_NOTIFICATIONS`-Laufzeitberechtigung (API 33+)
- [x] `targetSdk 35`; aktuell kein Native Code (16-KB-Seitengröße unkritisch;
      ⚠️ beim späteren OpenCV-Swap-in nur 16-KB-kompatible AARs verwenden)

## 5. Berechtigungen & Datenschutz (Transparenz)

Die App erklärt diese Punkte bereits im Onboarding (Prominent Disclosure
vor der Kamera-Berechtigung: nur Live-Posen-Verfolgung, keine
Speicherung/Übertragung). Details: `docs/PRIVACY-POLICY.md`.

| Datentyp | Verarbeitung |
| --- | --- |
| Kamera-Frames | nur live auf dem Gerät, **keine Speicherung, keine Übertragung** |
| Präziser Standort (Fangbuch-Pin) | **nur lokal** (Cloud-Backup per Data-Extraction-Rules ausgeschlossen; Gerät-zu-Gerät-Transfer erlaubt) |
| Ungefährer Standort (Wetter) | nur bei Nutzung der Prognose: Koordinaten → eigener Proxy → Wetterdienst; Antwort 30 Min. lokal gecacht; keine Verknüpfung mit Identität, keine Werbung/Tracker |
| Accounts / verkaufte Daten | keine |

## 6. Wetter-Keys & Proxy

- API-Keys gehören **nie** in die APK. Direkt-Key (Einstellungen) ist nur
  für Entwicklung; produktiv den eigenen Proxy nutzen (Code:
  `server/weather-proxy/`, Vertrag: `docs/WEATHER-PROXY.md`) und die
  Proxy-Basis-URL in der App eintragen.
- Attribution ist in der App vorhanden (Einstellungen:
  WeatherAPI.com/OpenWeatherMap). Provider-Tarifbedingungen beachten
  (siehe `docs/LICENSE-BOM.md`).
- Referenz-Proxy deployen (TLS davor schalten, HTTPS) — offen, solange
  kein eigener Server bereitsteht.

## 7. Vor jedem Release

- [ ] CI grün (Unit-Tests, Lint, Debug+Release, Emulator)
- [ ] Geräte-QA nach `docs/QA-DEVICE-TESTS.md` (Thermal-Soak, FPS,
      FGS-Verhalten, „Mit Video testen" mit eigenen Gewässeraufnahmen)
- [ ] Lizenz-Audit aktuell: `docs/LICENSE-BOM.md`
      (Apache-2.0-Stack, keine AGPL-Komponenten)
