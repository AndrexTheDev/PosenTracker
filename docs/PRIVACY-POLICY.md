# Datenschutzerklärung – PosenTracker

_Transparenz-Information zur App (Verteilung als APK, kein Store-Listing).
Vor einer öffentlichen Weitergabe der APK Platzhalter ausfüllen und durch
eine Rechtsprüfung ersetzen lassen. Stand: 31.12.2026._

PosenTracker ist eine lokale Angel-App zur optischen Überwachung von
Angelposen per Smartphone-Kamera. Die App ist **offline-first**: Es gibt
keine Accounts, keine Werbung, kein Tracking und keine Cloud-Synchronisation
der Nutzerdaten.

## 1. Kamera (Live-Tracking & Video-Test)

- Kamerabilder werden **ausschließlich live auf dem Gerät** ausgewertet
  (Pose-Verfolgung, Bissalarm), um die Warnung in Echtzeit auslösen zu können.
- Es werden **keine Fotos oder Videos der Kamera gespeichert oder übertragen**.
- **Ereignis-Clips (optional, nur wenn aktiviert):** Kurze MP4-Clips um
  erkannte Biss-Events (ohne Tonspur), lokal auf dem Gerät im Videos-Ordner
  „PosenTracker". Sie werden nicht übertragen und nach 7 Tagen automatisch
  gelöscht. Standardmäßig deaktiviert (Einstellungen).
- Im „Mit Video testen"-Modus liest die App eine vom Nutzer ausgewählte
  Videodatei lokal aus. Es werden **keine Kopien der Datei** angelegt und
  nichts davon übertragen.

## 2. Standort (GPS)

- **Fangbuch-Pin (präzise):** Nur wenn du aktiv einen Standort im Fangbuch
  speicherst, erfasst die App deine letzte bekannte GPS-Position. Sie wird
  **ausschließlich lokal auf dem Gerät** in der App-Datenbank gespeichert
  und niemals übertragen. Du kannst Einträge jederzeit in der App löschen.
- **Wetter (ungefähre Position):** Wenn du die Wettervorhersage/Bissprognose
  nutzt, werden Breitengrad und Längengrad deines Geräts an unseren
  Wetter-Proxy (und von dort an den Wetterdienst) übermittelt, um die
  Prognose für diesen Ort zu liefern. Der Proxy speichert diese Koordinaten
  nicht dauerhaft und verknüpft sie nicht mit deiner Identität.
  Die Antwort wird lokal zwischengespeichert (30 Minuten), sodass die
  Prognose auch offline verfügbar ist.

## 3. Lokale Daten

Folgende Daten bleiben auf deinem Gerät:

- Fangbuch-Einträge (Art, Länge, Gewicht, Köder, Montage, optionaler GPS-Pin)
- Sitzungen, Kalibrierungen und Bis-Ereignisse
- Einstellungen (Empfindlichkeit, Alarm, Wetteranbieter)
- Zwischengespeicherte Wetterdaten (30 Minuten)

Die Cloud-Sicherung (Auto Backup) ist für die Datenbank und Einstellungen
**deaktiviert**; lediglich die direkte Geräte-zu-Geräte-Übertragung beim
Wechsel eines Smartphones kann diese Daten lokal übernehmen.

## 4. Netzwerk & Drittanbieter

- Die App nutzt das Internet **nur** für Wetterdaten über unseren eigenen
  Server-Proxy. API-Schlüssel liegen niemals in der App.
- Wetterdienste: WeatherAPI.com bzw. OpenWeatherMap (Attribution in der App).
  Es gelten zusätzlich deren Datenschutzbestimmungen für die Übermittlung
  deiner Anfrage (IP-Adresse, Koordinaten).
- Keine Analyse-, Werbe- oder Tracking-SDKs.

## 5. Berechtigungen im Überblick

| Berechtigung | Zweck |
| --- | --- |
| Kamera | Live-Verfolgung der Angelpose |
| Vordergrunddienst (Kamera) | Verfolgung läuft bei geöffneter App zuverlässig weiter, inkl. Benachrichtigung |
| Benachrichtigungen | Sichtbarer Status +optionale Warnungen |
| Vibration | Bissalarm |
| Standort (ungefähr/präzise) | Wettervorhersage bzw. optionaler Fangbuch-Pin |
| Internet | Wetterdaten über unseren Proxy |

## 6. Löschung & Rechte

- Fangbuch-Einträge kannst du in der App einzeln löschen.
- Alle übrigen lokalen Daten löschst du durch Deinstallation der App
  bzw. über die Android-Einstellungen (App-Daten löschen).
- Server-seitig speichern wir keine personenbezogenen Nutzungsprofile.
  Für Auskunfts-/Löschanfragen hinsichtlich der Wetter-Proxy-Übermittlung
  kontaktiere uns über die unten genannte Adresse.

## 7. Kontakt

_Verantwortliche Stelle hier eintragen (Name, Adresse, E-Mail)._

---

## English summary

PosenTracker processes camera frames locally on your device to detect float
movement; no images or video are stored or uploaded. Catch-log entries
(including an optional precise GPS pin you explicitly save) stay in the
on-device database only and are excluded from cloud backup. Only when you
request a weather forecast are your device's latitude/longitude sent (via
our own proxy) to the weather provider; responses are cached locally for
30 minutes. No accounts, ads, analytics or tracking. Deleting the app or
clearing its data removes everything stored locally.
