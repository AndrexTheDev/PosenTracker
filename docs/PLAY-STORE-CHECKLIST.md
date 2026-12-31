# Play-Store-Launch-Checkliste

## 1. Foreground-Service-Deklaration (Android 14+, API 34)

Google Play verlangt für jeden FGS-Typ eine schriftliche Deklaration.
Für `camera` bereithalten:

- **Funktion:** Optische Live-Überwachung einer Angelpose per Kamera
  (Bissalarm). Die Kamera wird ausschließlich während einer aktiven,
  vom Nutzer gestarteten Session genutzt.
- **Auswirkung bei Unterbrechung:** Stoppt der Service, endet die
  Überwachung; der Nutzer sieht eine dauerhafte Benachrichtigung und
  kann jederzeit stoppen.
- **Use Case:** Aus den vordefinierten Play-Use-Cases den passenden
  wählen (z. B. „Camera / live monitoring“ o. ä.).
- **Demo-Video:** Drehbuch:
  1. App öffnen → Berechtigung erteilen.
  2. Pose im Bild antippen (Kalibrierung mit Lupe).
  3. Tracking starten → Benachrichtigung erscheint.
  4. Pose bewegt sich → Dip/Lift-Alarm (Ton + Vibration + TTS).
  5. Tracking stoppen → Benachrichtigung verschwindet.

## 2. Technische FGS-Compliance (bereits implementiert)

- [x] Manifest: `android:foregroundServiceType="camera"` +
      `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_CAMERA`
- [x] Start nur aus sichtbarer Activity / direkter Nutzerinteraktion
      (niemals Background / BOOT_COMPLETED)
- [x] Benachrichtigung in `onCreate` gebaut; `startForeground()` ohne
      Disk-/Netzwerk-I/O in `onStartCommand()` (5-s-Limit)
- [x] Kein Missbrauch von `dataSync`/`mediaProcessing` (6-h-Limit ab
      Android 15)
- [x] `POST_NOTIFICATIONS`-Laufzeitberechtigung (API 33+)

## 3. Datenschutz / Data Safety

- [ ] Data-Safety-Formular: „Keine Daten werden erhoben/weitergegeben“
      (alles lokal; Wetter nur via Proxy, keine personenbezogenen Daten)
- [ ] Datenschutzerklärung (URL) im Store-Listing
- [ ] Kamera-Nutzung in der Datenschutzerklärung beschreiben
      (nur Live-Analyse, keine Speicherung von Bildern/Video)
- [ ] GPS-Pin im Fangbuch als lokal kennzeichnen

## 4. API-Attribution & Keys

- [ ] WeatherAPI.com- bzw. OpenWeatherMap-Attribution im Listing + App
- [ ] Server-Proxy deployed; Keys nur serverseitig
- [ ] Tageslimit bei One Call 4.0 manuell auf 1.000/Tag setzen (falls genutzt)
- [ ] 429-Backoff + 30-min-Cache verifizieren

## 5. Store-Assets & QA

- [ ] App-Symbol, Screenshots (Tracking, Video-Test, Fangbuch)
- [ ] Feature-Grafik + Kurzbeschreibung (ehrliches Erwartungsmanagement)
- [ ] Test auf Mittelklasse-Gerät (20-24 fps Analyse, Thermal-Stufen)
- [ ] „Mit Video testen“-Modus mit eigenen Gewässeraufnahmen prüfen
- [ ] Release-Build mit R8/ProGuard + signierte AAB
- [ ] Lizenz-Audit (siehe LICENSE-BOM.md) abschließen
