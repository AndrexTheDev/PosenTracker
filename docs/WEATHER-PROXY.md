# Wetter-Proxy-Spezifikation

Die App spricht **niemals direkt** mit einem kostenpflichtigen Wetterdienst
und enthält **keine API-Schlüssel**. Alle Wetteranfragen laufen über deinen
eigenen Server-Proxy, der den Schlüssel serverseitig einsetzt
(siehe `WeatherRepository` in `data/weather/WeatherRepository.kt`).

## Endpunkt-Vertrag

```
GET {proxyBaseUrl}/weather?lat={lat}&lon={lon}&provider={weatherapi|openweathermap}
```

- `lat`/`lon`: Koordinaten des Geräts (Dezimalgrad).
- `provider`: `weatherapi` (Default) oder `openweathermap`.
- Die App sendet `Accept: application/json` und **kein** Auth-Header
  (aktuelle MVP-Fassung). Der Proxy muss die Missbrauchsabsicherung daher
  anders leisten (siehe Pflichten unten).

**Antwort:** Der Proxy gibt die **Rohantwort des Anbieters unverändert**
als JSON zurück (Status 200). Die App parst sie lokal und speichert den
Roh-Body 30 Minuten im Room-Cache (`WeatherCache`), sodass die Prognose
offline verfügbar ist. Fehler des Anbieters werden mit dessen HTTP-Status
durchgereicht; bei `429` respektiert die App `Retry-After` und wiederholt
mit exponentiellem Backoff (max. 3 Versuche).

## Pflichten des Proxys (vor Release!)

- [ ] **Heimlichen Zugriff verhindern:** Da die App (noch) keine
      Geräte-Anmeldung sendet, den Proxy mit Rate-Limit pro IP
      (z. B. 60 Anfragen/Min.), ggf. Referrer-/User-Agent-Prüfung und
      einem nicht erratbaren Pfad betreiben. Mittelfarr: Shared-Secret-
      Header aus der App definieren (App-Update nötig, s. Anmerkung unten).
- [ ] **Schlüssel serverseitig** in Umgebungsvariablen/Secret-Manager
      halten; niemals an die App ausliefern.
- [ ] **Upstream-Caching:** Antworten serverseitig für das
      Modell-Update-Intervall (30 Min.) pro gerundeter Koordinate
      (3 Dezimalstellen) cachen → schützt das API-Kontingent.
- [ ] **Provider-Konformität:** Nur kommerziell erlaubte Tarife nutzen
      (WeatherAPI.com Free 100k/Mon. mit Attribution **oder**
      OpenWeatherMap mit Attribution; **niemals** das kostenlose
      Open-Meteo-Tier `api.open-meteo.com` für kommerzielle Builds).
      Attribution („Weather data by …") muss in der App sichtbar bleiben
      (bereits in den Einstellungen vorhanden, vor Release im Listing
      wiederholen).
- [ ] **Datenschutz:** Koordinaten und IPs nicht dauerhaft speichern,
      Logs nur aggregiert/gekürzt (z. B. IP-Anonymisierung) vorhalten,
      Löschfristen kurz halten. Nur HTTPS ausliefern (TLS am Proxy).
- [ ] **Fehlertransparenz:** Bei Provider-Ausfall `502/503` mit
      `Retry-After` zurückgeben statt Fehlerseiten-HTML.

## Anmerkung: Geräte-Authentifizierung (später)

Für einen späteren Ausbau ist ein zusätzlicher Header wie
`X-App-Key: <shared secret>` oder eine Firebase-App-Check-/Play-Integrity-
Bindung vorgesehen. Der Client-Code (`fetchOnce`) ist der einzige Ort, der
angepasst werden muss; der Endpunkt-Vertrag oben bleibt kompatibel.

## Referenzimplementierung

Im Repo liegt eine lauffähige Referenz: [`server/weather-proxy/`](../server/weather-proxy/README.md)
(Python-Standardbibliothek, keine Dependencies) — inklusive 30-Min.-Cache,
IP-Rate-Limit, 429-Durchreichung mit `Retry-After` und Unit-Tests
(`python3 -m unittest discover -s server/weather-proxy`). Vor produktivem
Einsatz nur noch deployen (TLS via Reverse-Proxy davor schalten) und den
Provider-Key als Umgebungsvariable setzen.

## Verifikation

- Client-seitig abgedeckt durch JVM-Tests mit MockWebServer
  (`WeatherRepositoryTest`): Cache-Treffer (1 Request für 2 Aufrufe),
  429-Retry, 500-Fehlerpfad ohne Cache-Eintrag.
- Vor Release manuell prüfen: tote Zone (Flugmodus) → Prognose aus Cache;
  `Retry-After`-Verhalten mit gesetztem Provider-Limit.
