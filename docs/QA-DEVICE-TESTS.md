# Geräte-QA-Protokoll (manuell, vor Release)

Emulator/Lint/CI decken Logik und Build ab — die folgenden Punkte brauchen
echte Hardware (Mittelklasse-Gerät, Android 14+ empfohlen, plus ein
älteres Gerät mit API 26–28 für den Thermal-Fallback). Debug-APK-Paketname:
`de.posentracker.app.debug` (Release: `de.posentracker.app`).

## A. Tracking-Genauigkeit

- [ ] A/B-Vergleich Template vs. NanoTrack (Einstellungen → Tracker):
      denselben Clip im „Mit Video testen" mit beiden Backends laufen
      lassen; LOST_TRACK-Anzahl, Fehlalarme und Flüssigkeit notieren
      (NanoTrack muss sich mindestens behaupten)
- [ ] NanoTrack aktiv: kein Absturz, kein Dauer-Verlust bei schwachem
      Licht/Gegenlicht; bei Modell-/OpenCV-Fehlern Fallback aufs
      Template (Tracking läuft weiter)

- [ ] Entfernungen 10 m / 25 m / 40 m (Bändermaß abwerfen), Teleobjektiv-Sperre
      vs. „Auto": Pose bleibt im Bild, kein Springen des Zooms
- [ ] Ruhiges Wasser 10 Min.: ≤ 1 Fehlalarm, kein Tracking-Verlust
- [ ] Kabbelig/windig (Preset „Kabbelig"): Dip/Lift weiterhin erkennbar,
      Wellen-Baseline adaptiert (Schwellen sichtbar im Overlay)
- [ ] Gegenlicht/Sonnenglitzern: keine Dauer-Fehlalarme; ggf. EV-Korrektur
      und Exposure-Lock (Einstellungen) gegenprüfen
- [ ] Kalibrierung bei schwachem Licht (Abend): Auto-Linse, kein schwarzes Bild

## B. Dauerlauf & Thermal (60-Min.-Soak in der Sonne)

- [ ] Gerät in Sonne am Wasser 60 Min. Tracking; alle 10 Min. notieren:
      Thermal-Banner der App (Normal → Leicht → Moderat → Schwer), Gehäuse-Temp-Gefühl
- [ ] Parallel Systemstatus: `adb shell dumpsys thermalservice`
      (Status sollte zu den App-Stufen passen: NONE→LIGHT→MODERATE→SEVERE)
- [ ] Bei MODERATE: Analyse wirkt gedrosselt (Overlay weniger flüssig), App stabil
- [ ] Bei SEVERE: Schutzmodus-Hinweis erscheint, kein Absturz, kein Akku-Drain-Kollaps
- [ ] Akkuverbrauch über 60 Min. notieren (Ziel: kein >25 %/h auf Mittelklasse)

## C. Bildrate & Flüssigkeit

- [ ] Vorschau flüssig (kein Ruckeln): `adb shell dumpsys gfxinfo de.posentracker.app.debug framestats`
      (Janky frames im Blick behalten)
- [ ] Analyse-FPS plausibel 20–24 (Overlay-Updates), keine GC-Ruckler beim Starten

## D. Foreground-Service & Benachrichtigungen

- [ ] Tracking läuft weiter, wenn die App in den Hintergrund geht (Home-Button)
- [ ] Bildschirm aus (Power-Button): Tracking/Alarm funktioniert weiter;
      nach Entsperren unveränderte Session
- [ ] Benachrichtigung wird sofort angezeigt (Start < 5 s, kein ANR/Timeout)
- [ ] `POST_NOTIFICATIONS` verweigert → App erklärt, Tracking läuft trotzdem
      (nur ohne System-Benachrichtigung)
- [ ] App aus Recents wischen → Service beendet sich sauber, Kamera freigegeben
      (andere Kamera-App startet danach problemlos)

## E. „Mit Video testen"

- [ ] Verschiedene Clips: ruhiges Wasser, Kabbelig, Gegenlicht, verwackelt
- [ ] Seek-Slider + Pause reagieren; Ereignisse mit Zeitstempeln plausibel
- [ ] Keineapp-interne Kopie der Datei (Speicher/Ansicht Dateimanager prüfen)
- [ ] Große Datei (4K/2 GB) ohne Absturz (ggf. langsam, aber stabil)

## F. Offline, Fangbuch & Backup

- [ ] Flugmodus: Tracking, Alarme, Fangbuch, Video-Test voll funktionsfähig
- [ ] Wetterkarte im Flugmodus zeigt Cache bzw. saubere Fehler-Meldung
- [ ] Fangbuch-Eintrag mit GPS-Pin anlegen; Eintrag löschen funktioniert
- [ ] CSV-Export („Fangbuch als CSV exportieren") erzeugt eine Datei mit
      Kopfzeile + allen Einträgen (UTF-8; Kommas/Anführungszeichen in
      Notizen korrekt quotiert; GPS-Pin nur, wenn gesetzt)
- [ ] Backup-Gegenprobe: `adb backup` ist deaktiviert bzw. Datenbank liegt
      **nicht** im Cloud-Backup (Data-Extraction-Rules); Gerät-zu-Gerät-Transfer
      übernimmt die Datenbank (optional, falls zweites Gerät verfügbar)

## G. Audio & Vibration

- [ ] Klingelton lautlos gestellt → Bissalarm trotzdem laut (USAGE_ALARM)
- [ ] Bei stumm geschaltetem Medienkanal: Vibration + TTS erkennbar
- [ ] TTS deutsch („Dip", „Lift", „Pose weg")

## H. Ereignis-Clips (optional, Einstellung „Ereignis-Clips")

- [ ] Deaktiviert (Standard): keine Dateien im Ordner „Movies/PosenTracker",
      kein nennenswerter Speicherverbrauch im Dauerlauf
- [ ] Aktiviert + Tracking läuft: nach Dip/Lift-Event erscheinen
      `event_<Zeitstempel>_{pre,event,post}.mp4` im Videos-Ordner,
      abspielbar, ohne Tonspur, Inhalt plausibel (pre = vor dem Event,
      post ≈ 3 s danach)
- [ ] Hitze-Test (Sonne): ab Thermal ≥ MODERATE keine neuen Clips
- [ ] Deaktivieren + Neustart: keine weitere Aufzeichnung;
      8 Tage alte Clips sind automatisch gelöscht

## I. Datensatz-Export (Phase 2, Video-Test)

- [ ] Video-Test: Analyse mit Kalibrierung laufen lassen, danach
      „Als Datensatz exportieren (Frames + Labels)“ tippen → Fortschritt,
      danach Zähler (Frames/mit Label/Hintergrund) + Zielpfad sichtbar
- [ ] Per USB/Dateimanager prüfen:
      `Android/data/de.posentracker.app/files/float-dataset/<Session>/`
      enthält `img_*.jpg` + `img_*.txt` (Paare), `session.json`;
      Stichprobe: Label-Boxen plausibel auf der Pose, leere `.txt` nur
      bei Frames ohne sichtbare Pose
- [ ] Session-Ordner nach `ml/float-detector/data/raw/<session>/`
      kopieren und `prepare_dataset.py` laufen lassen → 0 Validierungsfehler
      (außer ggf. erwartbaren leeren Labels zum Gegenprüfen in CVAT)

## J. Detektor-Relock (Phase 2b, experimentell)

- [ ] Einstellung „NanoDet (OpenCV)“ wählen + Tracking starten: App
      verhält sich exakt wie mit „Aus“ (kein Modell gebündelt →
      Factory-Fallback `NoOpDetector`), kein Absturz, keine
      FPS-Einbuße (Detektor läuft nie im Hot-Path)
- [ ] Später mit gebündeltem Modell: Pose verdecken/Verlust erzwingen →
      Wiedererfassung nur bei starkem Treffer (Score ≥ 0,5), max. ≈2 Hz

## Ergebnis dokumentieren

Pro Lauf: Gerät/Android-Version, Datum, Wetter/Wind, alle Checkboxen +
Fehler mit Zeitstempel. Fehler, die nur bei MODERATE/SEVERE-Thermal oder
bestimmten OEMs auftreten, als GitHub-Issue mit `dumpsys thermalservice`-
Auszug festhalten.
