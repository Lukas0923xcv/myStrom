# Zugriff von aussen über Cloudflare Tunnel

Die App erreicht den Server über `https://mystrom.server-lukas.com`. Die Subdomain ist ein Platzhalter: überall in dieser Anleitung durch die echte ersetzen.

cloudflared läuft getrennt vom myStrom-Server, im gleichen Container oder in einem eigenen. Der Server selbst weiss nichts vom Tunnel; er spricht nur HTTP auf Port 8080 im LAN. Die Stecker sind nie von aussen erreichbar, der Tunnel zeigt ausschliesslich auf den Server.

## Variante A: Tunnel im Cloudflare-Dashboard verwalten

Wenn bereits ein Tunnel für `server-lukas.com` läuft, nur einen Public Hostname ergänzen:

1. Cloudflare Zero Trust, Networks, Tunnels, den bestehenden Tunnel öffnen
2. Public Hostname hinzufügen:
   - Subdomain: `mystrom`, Domain: `server-lukas.com`
   - Service: `HTTP`, URL: `<IP des myStrom-Containers>:8080` (oder `localhost:8080`, wenn cloudflared im selben Container läuft)
3. Speichern. Der DNS-Eintrag wird automatisch angelegt.

## Variante B: lokal verwalteter Tunnel (config.yml)

`/etc/cloudflared/config.yml` auf dem cloudflared-Host:

```yaml
tunnel: <TUNNEL-UUID>
credentials-file: /etc/cloudflared/<TUNNEL-UUID>.json

ingress:
  - hostname: mystrom.server-lukas.com
    service: http://192.168.1.50:8080   # IP des myStrom-Containers
  - service: http_status:404
```

DNS-Eintrag anlegen und cloudflared neu starten:

```bash
cloudflared tunnel route dns <TUNNEL-NAME> mystrom.server-lukas.com
```

```bash
systemctl restart cloudflared
```

## trusted_proxies setzen

Der Server begrenzt fehlgeschlagene Anmeldungen pro Client-IP. Hinter dem Tunnel kommen alle Anfragen von cloudflared; die echte IP steht im Header `CF-Connecting-IP`. Diesem Header glaubt der Server nur, wenn die Anfrage von einer Adresse in `trusted_proxies` kommt. Sonst könnte jeder im LAN eine falsche IP mitschicken und die Sperre umgehen.

- cloudflared im selben Container: nichts zu tun, `127.0.0.1` ist voreingestellt.
- cloudflared in einem anderen Container: dessen IP ergänzen und den Dienst neu starten.

```toml
[server]
trusted_proxies = ["127.0.0.1", "::1", "192.168.1.60"]
```

## Cloudflare Access

Keine Access-Anwendung mit Browser-Login vor die Subdomain legen. Die App kann den Login nicht durchführen und bekäme statt JSON eine Login-Seite. Geschützt ist die API durch den API-Schlüssel (32 Zufallsbytes) und die Sperre nach Fehlversuchen.

Wer trotzdem eine zusätzliche Hürde will: eine WAF-Regel (Security, WAF, Custom rules), die Anfragen ausserhalb der Schweiz blockiert:

```
(http.host eq "mystrom.server-lukas.com" and ip.geoip.country ne "CH")
```

Nachteil: Im Ausland funktioniert die App dann nicht.

## Live-Updates (Server-Sent Events)

Der Endpunkt `/api/v1/stream` hält eine HTTP-Verbindung offen. Cloudflare leitet `text/event-stream` ungepuffert weiter, schliesst aber Verbindungen ohne Daten nach 100 Sekunden. Der Server schickt deshalb alle 15 Sekunden einen Kommentar. Die App verbindet sich nach einem Abbruch selbst neu.

## Test

Ohne Schlüssel, muss `{"status":"ok"}` liefern:

```bash
curl https://mystrom.server-lukas.com/healthz
```

Mit Schlüssel:

```bash
curl -H "Authorization: Bearer <API-SCHLÜSSEL>" https://mystrom.server-lukas.com/api/v1/system
```

Live-Stream (bricht mit Ctrl-C ab):

```bash
curl -N -H "Authorization: Bearer <API-SCHLÜSSEL>" https://mystrom.server-lukas.com/api/v1/stream
```
