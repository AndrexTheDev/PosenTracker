# PosenTracker Wetter-Proxy (Referenzimplementierung)

Minimaler, dependency-freier Reverse-Proxy (nur Python-Standardbibliothek),
der die Anforderungen aus [`docs/WEATHER-PROXY.md`](../../docs/WEATHER-PROXY.md)
erfüllt:

- Der API-Schlüssel lebt **nur serverseitig** (Umgebungsvariable), nie in der App.
- `GET /weather?lat=…&lon=…&provider=weatherapi|openweathermap` → Anbieter-Antwort
  wird **unverändert** (Roh-JSON) zurückgegeben; Provider-Fehler inkl. `429` +
  `Retry-After` werden durchgereicht.
- **30-Minuten-Cache** pro gerundeter Koordinate (3 Dezimalstellen) schützt das
  API-Kontingent.
- **Rate-Limit** pro IP (Default: 60 Anfragen/Minute, `PROXY_RATE_LIMIT_PER_MIN`).
- **Keine Koordinaten in Logs** (Access-Log ohne Query-String), keine Persistenz.

## Start

```bash
export WEATHERAPI_KEY=...            # oder OPENWEATHERMAP_KEY=...
export PORT=8787                     # optional
python3 proxy.py
```

> ⚠️ **TLS:** Die App erwartet in Produktion HTTPS. Betreibe den Proxy hinter
> einem TLS-terminierenden Reverse-Proxy (z. B. Caddy/nginx) oder einer
> Plattform-Ingress und stelle die Proxy-Basis-URL in der App entsprechend ein
> (Einstellungen → Server-Proxy Basis-URL).

## Tests

```bash
python3 -m unittest discover -s . -v
```

Die Tests starten einen Fake-Upstream und den echten Proxy auf ephemeren Ports
und prüfen Weiterleitung, Cache-Verhalten (`X-Cache: MISS/HIT`), 400-Fälle,
429-Durchreichung mit `Retry-After` sowie den Rate-Limiter.

## Deployment-Notizen

- Prozess hinter systemd/Container-Runner betreiben; Umgebungswerte aus dem
  Secret-Store der Plattform beziehen, nicht ins Repo schreiben.
- Der Proxy liest den Key bei **jeder** Anfrage aus der Umgebung —
  Key-Rotation ohne Neustart möglich (Plattform-Abhängig).
- Für harten Missbrauchsschutz zusätzlich IP-Allowlisting/Geo-Regeln am
  Reverse-Proxy erwägen (die App sendet aktuell kein Auth-Header; siehe
  Spec-Abschnitt „Geräte-Authentifizierung (später)").
