# Benachrichtigungen über ntfy

Der Server schickt Meldungen der Regeln an deinen selbst gehosteten ntfy-Server. Auf dem Handy kommen sie über die ntfy-App an; die myStrom-App selbst hat keine Push-Funktion.

## ntfy vorbereiten

Ein Topic wählen, zum Beispiel `mystrom`. Ist auf dem ntfy-Server die Zugriffskontrolle aktiv (`auth-default-access: deny-all`), einen Benutzer mit Schreibrecht und ein Token anlegen:

```bash
ntfy user add mystrom-server
```

```bash
ntfy access mystrom-server mystrom write-only
```

```bash
ntfy token add mystrom-server
```

Für das Handy einen eigenen Benutzer mit Leserecht (`read-only`) verwenden.

## Server konfigurieren

In `/etc/mystrom-server/config.toml`:

```toml
[ntfy]
url = "https://ntfy.server-lukas.com"
topic = "mystrom"
token = "tk_..."   # leer lassen, wenn das Topic offen ist
```

Dann neu starten:

```bash
systemctl restart mystrom-server
```

Testnachricht senden (geht auch in der App unter Einstellungen):

```bash
curl -X POST -H "Authorization: Bearer <API-SCHLÜSSEL>" http://127.0.0.1:8080/api/v1/system/test-notification
```

Antwortet der Server mit `ntfy_not_configured`, fehlt `url` oder `topic`. Bei `ntfy_failed` steht der Grund im Log (`journalctl -u mystrom-server`).

## Handy einrichten

1. ntfy aus dem Play Store oder F-Droid installieren
2. Abonnieren, «Anderen Server verwenden», die ntfy-URL eintragen
3. Topic `mystrom` eingeben; bei Zugriffskontrolle Benutzer und Passwort des Lesebenutzers hinterlegen

## Was gemeldet wird

| Regel | Titel | Text |
|---|---|---|
| Fertig | «Waschmaschine: fertig» | «Die Leistung liegt seit 5 Minuten unter 3 W.» |
| Schwellwert | «Heizlüfter: hohe Leistung» | «Über 1500 W seit 30 Minuten (aktuell 1820 W).» |
| Temperatur | «Boiler: Temperatur zu hoch» | «68 °C gemessen, Grenzwert 60 °C.» |
| Offline | «Kühlschrank: offline» | «Seit 10 Minuten nicht erreichbar.» |
| Wieder online (ab 0.2, wenn in der Regel eingeschaltet) | «Kühlschrank: wieder online» | «Nach 25 Minuten wieder erreichbar.» |
| Standby-Aus (ab 0.2) | «Fernseher: Standby» | «Seit 15 Minuten unter 5 W. Das Gerät wurde ausgeschaltet.» |

Statt des Gerätenamens steht der Regelname im Titel, wenn die Regel einen hat. Schaltet eine Regel das Gerät aus, steht zusätzlich «Das Gerät wurde ausgeschaltet.» im Text.

Die Priorität stellst du pro Regel in der App ein. Sie entspricht direkt den ntfy-Prioritäten:

| Wert | ntfy | Verhalten auf Android |
|---|---|---|
| 1 | min | keine Benachrichtigung in der Statusleiste |
| 2 | low | still |
| 3 | default | normaler Ton |
| 4 | high | Ton, Pop-over |
| 5 | urgent | wie 4, durchdringt «Nicht stören» je nach Einstellung |

Jede Regel hat eine Pause (Cooldown, Standard 30 Minuten), in der sie nicht erneut meldet.

## Wochenbericht (ab 0.2)

Auf Wunsch schickt der Server einmal pro Woche eine Übersicht: Verbrauch der letzten 7 Tage insgesamt und pro Gerät, die Veränderung gegenüber der Woche davor und, mit Strompreis, die Kosten. In `/etc/mystrom-server/config.toml`:

```toml
[report]
weekly = true
weekday = 7            # 1 = Montag ... 7 = Sonntag
time = "19:00"
price_rp_per_kwh = 29.5
```

Danach den Dienst neu starten. Ausprobieren, ohne auf Sonntag zu warten:

```bash
/opt/mystrom-server/venv/bin/mystrom-server --config /etc/mystrom-server/config.toml report
```

Beispiel:

```
Verbrauch der letzten 7 Tage
Total 18.4 kWh, CHF 5.43
-6 % gegenüber der Woche davor
Boiler: 11.2 kWh
Waschmaschine: 4.1 kWh
Kühlschrank: 3.1 kWh
```

## Technische Details

Der Server veröffentlicht per JSON (`POST` auf die Basis-URL mit `topic`, `title`, `message`, `priority`, `tags`) statt mit HTTP-Headern, weil Header keine Umlaute erlauben. Schlägt das Senden fehl, versucht er es nach 2 und nach 10 Sekunden erneut. Klappt es auch dann nicht, steht im Ereignisprotokoll «Benachrichtigung nicht zugestellt». Das Senden läuft im Hintergrund und hält weder das Abfragen der Stecker noch die Regeln auf.

Für ntfy verwendet der Server die Proxy-Einstellungen der Umgebung (`HTTPS_PROXY`), für die Stecker bewusst nicht.
