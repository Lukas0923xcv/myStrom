# myStrom Homelab

Steuerung und Verbrauchsmessung für myStrom WiFi Switches (CH v1, CH v2, EU, Zero) ohne Cloud. Ein kleiner Python-Server im Homelab spricht mit den Steckern im LAN; eine Android-App spricht nur mit dem Server, von unterwegs über einen Cloudflare Tunnel.

```
Android-App ──HTTPS──> Cloudflare Tunnel ──HTTP──> myStrom-Server (LXC) ──HTTP──> Stecker im LAN
                                                         │
                                                         └──> ntfy (Benachrichtigungen)
```

## Was es kann

- Stecker per automatischer Suche (UDP 7979) oder per IP-Adresse hinzufügen, umbenennen, Symbol und Kategorie setzen, optionales Stecker-Token
- Ein, Aus, Umschalten; Live-Leistung in der App ohne Polling (Server-Sent Events)
- Alle 30 Sekunden Messwerte speichern: Leistung, Zustand, Temperatur, Energie. Der kWh-Zähler läuft über Neustarts der Stecker hinweg weiter.
- Verlauf pro Tag, Woche, Monat und Jahr, Verbrauch heute/Woche/Monat/Jahr
- Gruppen (mehrere Stecker gemeinsam schalten) und Szenen (jeder Stecker in einen festen Zustand)
- Zeitpläne nach Uhrzeit und Wochentagen, Timer («Ausschalten in 30 Minuten») und automatisches Ausschalten nach einer festen Zeit
- Regeln mit Benachrichtigung über ntfy: Gerät fertig (z. B. Waschmaschine), Leistung zu hoch, Temperatur zu hoch, Gerät offline
- Ereignisprotokoll mit Quelle (App, Zeitplan, Timer, Regel, Taste am Gerät)
- Zwei Widgets für den Startbildschirm

Aufbewahrung: Rohdaten 30 Tage, 5-Minuten-Werte 1 Jahr, Stundenwerte unbegrenzt. Alle Zeiten in Europe/Zurich, Sommer- und Winterzeit werden berücksichtigt.

## Projektstruktur

| Ordner | Inhalt |
|---|---|
| `server/` | Python-Server (FastAPI, SQLite), Installationsskripte, Tests, `openapi.json` |
| `app/` | Android-App (Kotlin, Jetpack Compose) |
| `docs/` | Anleitungen: [Installation](docs/install.md), [Cloudflare Tunnel](docs/cloudflare-tunnel.md), [ntfy](docs/ntfy.md), [Planung](docs/plan.md) |

## Server installieren

Kurzfassung für einen frischen Debian-12- oder -13-Container auf Proxmox (als root):

```bash
apt-get update && apt-get install -y git
```

```bash
git clone https://github.com/Lukas0923xcv/myStrom.git /root/myStrom
```

```bash
/root/myStrom/server/install.sh
```

Das Skript installiert alles, richtet den Dienst `mystrom-server` ein und zeigt am Ende **einmalig den API-Schlüssel** an. Diesen sofort im Passwortmanager speichern: Auf dem Server liegt nur sein Hash.

Der Server lauscht danach auf Port 8080. Funktionstest:

```bash
curl http://127.0.0.1:8080/healthz
```

Details, Konfiguration, Aktualisieren, Entfernen und Fehlersuche: [docs/install.md](docs/install.md). Für den Zugriff von unterwegs: [docs/cloudflare-tunnel.md](docs/cloudflare-tunnel.md). Für Benachrichtigungen: [docs/ntfy.md](docs/ntfy.md).

Aktualisieren:

```bash
/opt/mystrom-server/src/server/update.sh
```

## App bauen

Voraussetzungen:

- JDK 17 oder neuer (getestet mit 21)
- Android SDK mit Plattform 37.2 und Build-Tools 37, am einfachsten über Android Studio. Ohne Android Studio: die Command-line Tools installieren und den Pfad in `app/local.properties` eintragen, z. B. `sdk.dir=$HOME/Android/Sdk` mit ausgeschriebenem Pfad.

Debug-APK bauen:

```bash
cd app
```

```bash
./gradlew assembleDebug
```

Die APK liegt danach in `app/app/build/outputs/apk/debug/app-debug.apk`. Installieren per USB-Debugging:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Oder die Datei aufs Handy kopieren und dort öffnen (Installation aus unbekannten Quellen erlauben).

Signaturschlüssel: Android installiert ein Update nur über eine App mit derselben Signatur, und nur dann bleiben Server-Adresse und API-Schlüssel erhalten. Liegt `app/keystore.properties` vor, signiert der Build mit dem dort angegebenen Schlüssel, sonst mit dem zufälligen Debug-Schlüssel des jeweiligen Rechners. Beide Dateien sind nicht im Repository, weil es öffentlich ist. Inhalt von `app/keystore.properties`:

```
storeFile=signing/mystrom-signing.keystore
storePassword=android
keyAlias=androiddebugkey
keyPassword=android
```

Die Schlüsseldatei selbst gehört nach `app/signing/mystrom-signing.keystore`.

Der API-Teil der App wird bei jedem Build aus `server/openapi.json` erzeugt. Ändert sich die Server-API, zuerst im Ordner `server` die Spezifikation neu schreiben:

```bash
python scripts/export_openapi.py
```

## App verbinden

1. App öffnen, es erscheint die Einrichtung.
2. Server-Adresse eingeben, zum Beispiel `mystrom.server-lukas.com` (ohne `https://` geht auch) oder im LAN `http://192.168.1.50:8080`.
3. API-Schlüssel aus der Ausgabe von `install.sh` einfügen.
4. «Verbindung testen», dann «Speichern und weiter».

Die App unterscheidet drei Fehlerfälle: Server nicht erreichbar, API-Schlüssel falsch (nach 10 Fehlversuchen sperrt der Server die IP für 15 Minuten) und Stecker offline.

Benachrichtigungen kommen über die ntfy-App, nicht über die myStrom-App. Einrichtung in [docs/ntfy.md](docs/ntfy.md); unter Einstellungen in der App lässt sich eine Testnachricht senden.

Widgets: lange auf den Startbildschirm tippen, Widgets, myStrom. «Stecker» zeigt einen Stecker und schaltet ihn mit einem Tippen; «Mehrere Stecker» zeigt eine Auswahl oder eine Gruppe. Android erlaubt eine Hintergrundaktualisierung höchstens alle 15 Minuten; nach einem Tippen und bei geöffneter App sind die Werte sofort aktuell.

## Entwicklung

Server-Tests (Python 3.11 oder neuer):

```bash
cd server
```

```bash
python3 -m venv .venv && .venv/bin/pip install -e ".[dev]"
```

```bash
.venv/bin/pytest
```

Die Tests brauchen keine Hardware: `server/tests/fakeplug.py` ahmt einen Stecker nach, inklusive Token, CORS-Regel, Neustart und Ausfall. Er lässt sich auch einzeln starten, um Server und App ohne echten Stecker auszuprobieren:

```bash
.venv/bin/python -m tests.fakeplug --port 8081
```

App-Tests (JVM, ohne Emulator):

```bash
cd app && ./gradlew testDebugUnitTest
```

Mit laufendem Server und Fake-Stecker prüft `ServerContractTest` die ganze Kette von der App bis zum Server. Dafür `MYSTROM_IT_URL`, `MYSTROM_IT_KEY` und `MYSTROM_IT_PLUG` (z. B. `127.0.0.1:8081`) setzen.

## Stand und bekannte Grenzen

- Server und Installationsskripte sind getestet (91 Tests; `install.sh`, `update.sh` und `uninstall.sh` in Debian-12- und -13-Containern mit systemd). Mit einem echten myStrom-Stecker wurde noch nicht getestet; die Geräte-API wurde gegen die offizielle Dokumentation unter api.mystrom.ch geprüft.
- Die App wurde gebaut und mit JVM-Tests sowie einem Vertragstest gegen den echten Server geprüft, aber noch nicht auf einem Gerät oder Emulator ausgeführt.
- Die automatische Suche funktioniert nur, wenn Server und Stecker im gleichen Netzsegment sind.
- Die App verwendet Kotlin 2.4.21, weil Hilt 2.61 Kotlin 2.5 noch nicht unterstützt.
- Platzhalter: Die Subdomain `mystrom.server-lukas.com` in den Anleitungen durch die echte ersetzen.
