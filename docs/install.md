# Server installieren

Ziel ist ein frischer Debian-12- oder Debian-13-Container (LXC) auf Proxmox, ohne Docker. Getestet mit `install.sh` auf Debian 12.15 und 13.7.

## Voraussetzungen

- Debian 12 oder 13, Python 3.11 oder neuer (das `python3` von Debian reicht, `install.sh` installiert es bei Bedarf)
- 1 CPU-Kern, 512 MB RAM und 2 GB Speicher reichen für eine Handvoll Stecker
- Der Container hängt im gleichen LAN/VLAN wie die Stecker. Die automatische Suche (UDP-Broadcast auf Port 7979) funktioniert nur im gleichen Netzsegment. Stecker in einem anderen VLAN fügst du per IP-Adresse hinzu.
- Zugriff auf GitHub und PyPI während der Installation

Beispiel für einen Container auf dem Proxmox-Host (Template-Name und Speicher anpassen):

```bash
pct create 120 local:vztmpl/debian-12-standard_12.12-1_amd64.tar.zst --hostname mystrom --cores 1 --memory 512 --rootfs local-lvm:4 --net0 name=eth0,bridge=vmbr0,ip=dhcp --unprivileged 1 --features nesting=1 --start 1
```

`nesting=1` erlaubt systemd, den Dienst abzuschotten. Ohne `nesting` startet der Dienst trotzdem: `install.sh` erkennt den Fehler `226/NAMESPACE` und schaltet die betroffenen Optionen per Drop-in (`/etc/systemd/system/mystrom-server.service.d/lxc.conf`) ab.

Den Stecker-IPs solltest du im Router feste Adressen geben. Ändert sich eine IP trotzdem, übernimmt der Server die neue Adresse automatisch, sobald der Stecker sich per UDP meldet.

## Installation

Im Container als root:

```bash
apt-get update && apt-get install -y git
```

```bash
git clone https://github.com/Lukas0923xcv/myStrom.git /root/myStrom
```

```bash
/root/myStrom/server/install.sh
```

Das Skript

1. installiert `python3`, `python3-venv`, `git`,
2. legt den Systembenutzer `mystrom` an,
3. kopiert den Quellcode nach `/opt/mystrom-server/src` und richtet das venv in `/opt/mystrom-server/venv` ein,
4. erzeugt `/etc/mystrom-server/config.toml` mit einem neuen API-Schlüssel,
5. legt die Datenbank in `/var/lib/mystrom-server` an,
6. installiert, aktiviert und startet den systemd-Dienst `mystrom-server`,
7. zeigt den API-Schlüssel einmal an.

Den API-Schlüssel sofort im Passwortmanager speichern. Auf dem Server liegt nur sein SHA-256-Hash, er lässt sich nicht wieder anzeigen.

Optionen: `--port 8090` setzt beim ersten Lauf einen anderen Port, `--no-start` installiert ohne den Dienst zu starten.

Das Skript lässt sich gefahrlos erneut ausführen. Eine bestehende Konfiguration bleibt unverändert, und es wird kein neuer Schlüssel erzeugt.

## Dateien

| Pfad | Inhalt |
|---|---|
| `/opt/mystrom-server/src` | Git-Checkout (wird von `update.sh` aktualisiert) |
| `/opt/mystrom-server/venv` | Python-Umgebung |
| `/etc/mystrom-server/config.toml` | Konfiguration, Rechte `root:mystrom 640` |
| `/var/lib/mystrom-server/mystrom.db` | SQLite-Datenbank (WAL) |
| `/var/lib/mystrom-server/backup-*.db` | die drei letzten Sicherungen von `update.sh` |
| `/etc/systemd/system/mystrom-server.service` | systemd-Unit |

## Konfiguration

Alle Einstellungen mit Erklärungen stehen in [`server/config.example.toml`](../server/config.example.toml). Die wichtigsten:

| Abschnitt | Schlüssel | Standard | Bedeutung |
|---|---|---|---|
| `[server]` | `port` | 8080 | Port, auf dem der Server auf allen Schnittstellen lauscht |
| `[server]` | `trusted_proxies` | `127.0.0.1`, `::1` | Adressen, von denen `CF-Connecting-IP` akzeptiert wird, siehe [cloudflare-tunnel.md](cloudflare-tunnel.md) |
| `[polling]` | `interval_seconds` | 30 | Abfrageintervall pro Stecker |
| `[location]` | `latitude`, `longitude` | Zürich | Standort für Zeitpläne nach Sonnenaufgang/-untergang (ab 0.2) |
| `[polling]` | `offline_after_failures` | 3 | Fehlversuche bis «offline» |
| `[ntfy]` | `url`, `topic`, `token` | leer | Benachrichtigungen, siehe [ntfy.md](ntfy.md) |

Nach einer Änderung:

```bash
systemctl restart mystrom-server
```

## Betrieb

Log ansehen:

```bash
journalctl -u mystrom-server -f
```

Status:

```bash
systemctl status mystrom-server
```

Funktionstest ohne Schlüssel:

```bash
curl http://127.0.0.1:8080/healthz
```

Neuer API-Schlüssel (der alte wird ungültig):

```bash
/opt/mystrom-server/venv/bin/mystrom-server gen-key
```

Den ausgegebenen `api_key_sha256` in `/etc/mystrom-server/config.toml` eintragen, den Dienst neu starten und den neuen `api_key` in der App unter Einstellungen hinterlegen.

## Aktualisieren

```bash
/opt/mystrom-server/src/server/update.sh
```

Das Skript holt die neue Version per `git pull`, aktualisiert das venv, stoppt den Dienst, sichert die Datenbank, führt die Datenbank-Migrationen aus und startet den Dienst wieder. Getestet für den Schritt von 0.1 auf 0.2: Geräte, Regeln, Zeitpläne und Verlauf bleiben erhalten. Die Abschnitte `[location]` muss man nicht ergänzen; ohne sie gilt Zürich. Ist das Repository privat und der Container hat keinen Zugriff, kopiert `--from` den Stand aus einem anderen Checkout:

```bash
/opt/mystrom-server/src/server/update.sh --from /root/myStrom
```

## Entfernen

```bash
/opt/mystrom-server/src/server/uninstall.sh
```

Konfiguration und Datenbank bleiben dabei erhalten; eine spätere Installation übernimmt sie. Mit `--purge` werden auch `/etc/mystrom-server`, `/var/lib/mystrom-server` und der Benutzer `mystrom` gelöscht.

## Sicherung

Für eine Sicherung im laufenden Betrieb die SQLite-Backup-Funktion verwenden, nicht `cp` (wegen der WAL-Datei):

```bash
runuser -u mystrom -- /opt/mystrom-server/venv/bin/python -c "import sqlite3; s=sqlite3.connect('/var/lib/mystrom-server/mystrom.db'); d=sqlite3.connect('/root/mystrom-backup.db'); s.backup(d)"
```

Alternativ sichert ein Proxmox-Backup des ganzen Containers auch die Datenbank.

## Fehlersuche

| Symptom | Ursache und Lösung |
|---|---|
| Stecker erscheint nicht unter «Suchen» | Broadcasts kommen nicht über VLAN-Grenzen. Stecker per IP hinzufügen. |
| Hinzufügen meldet `device_auth_failed` | Im Stecker ist ein API-Token gesetzt (Web-Oberfläche des Steckers). Token in der App angeben. |
| Hinzufügen meldet `device_unreachable` | IP falsch, Stecker im anderen Netz, oder eine Firewall blockiert Port 80 vom Container zum Stecker. |
| Dienst startet nicht, Status `226/NAMESPACE` | Wird von `install.sh` und `update.sh` automatisch behoben. Von Hand: Drop-in wie oben beschrieben anlegen. |
| App meldet «Zu viele Fehlversuche» | Die IP ist nach 10 falschen Schlüsseln für 15 Minuten gesperrt. Warten oder den Dienst neu starten. |
