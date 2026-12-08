# Abfuhrplan – Plugin für Kiosk Satellite

Zeigt die nächste Abfuhr von **Gelber, Schwarzer (Rest-), Blauer (Papier-) und Brauner (Bio-)Tonne** aus einem Home-Assistant-Abfallkalender. Jede Tonne erscheint als gezeichnete Mülltonne in ihrer Farbe, mit „Heute“, „Morgen“ oder „in 8 Tagen“ und dem Datum.

- **Nur Tonnen:** Termine werden über Stichworte im Titel den Tonnen zugeordnet. Alles andere im Kalender (Schadstoffmobil, Feiertage …) wird ignoriert.
- **Hervorhebung:** Abfuhren heute und morgen sind farbig hinterlegt
- **Zwei Darstellungen:** Kacheln nebeneinander (Standard) oder eine Liste mit einer Zeile pro Tonne
- **Erinnerung (optional):** Das Panel öffnet sich am Abend vor einer Abfuhr einmal von selbst (ab einer wählbaren Uhrzeit)
- **Sensoren für Home Assistant** (über ESPHome): „Nächste Abfuhr“, „Morgen abgeholt“, „Abfuhr morgen“ (an/aus) und „Tage bis …“ pro Tonne
- **Anpassbar:** Name, Stichworte und Farbe jeder Tonne. Eine Tonne ohne Stichworte wird ausgeblendet.

## Voraussetzungen

- Kiosk Satellite **2026.11.14** oder neuer, mit eingerichteter Home-Assistant-Verbindung
- Eine **Kalender-Entität** mit den Abfuhrterminen, zum Beispiel aus
  - [Waste Collection Schedule](https://github.com/mampfes/hacs_waste_collection_schedule) (HACS; legt eine `calendar.*`-Entität an),
  - der ICS-Datei deines Entsorgers über die Integration *Remote Calendar* oder *Local Calendar*,
  - oder einem Google-/CalDAV-Kalender.

Das Plugin liest die Termine über die Aktion `calendar.get_events`. Sensoren wie `sensor.gelbe_tonne` werden nicht gelesen.

## Stichworte

Ein Termin gehört zu einer Tonne, wenn sein Titel eines der Stichworte enthält. Groß- und Kleinschreibung spielen keine Rolle. Die Stichworte werden durch Kommas getrennt. Voreingestellt sind:

| Tonne | Standard-Stichworte |
| --- | --- |
| Gelbe Tonne | Gelbe Tonne, Gelber Sack, Wertstoff, Verpackung, Leichtverpackung, LVP |
| Restmüll | Restmüll, Restabfall, Hausmüll, Schwarze Tonne, Graue Tonne |
| Papier | Papier, Pappe, Altpapier, Blaue Tonne, PPK |
| Biotonne | Bio, Braune Tonne, Grüne Tonne |

Ein Termin wie „Restmüll + Papier“ zählt für beide Tonnen. Zeigt das Panel „Keine Abfuhr gefunden“, passen die Stichworte nicht zu den Termintiteln in deinem Kalender.

## Bauen und installieren

Genau wie beim Plugin „Kommende Termine“:

- **GitHub:** Den Ordner als öffentliches Repository hochladen und ein Release mit Tag `v1.0.0` veröffentlichen. Der Workflow baut die ZIP-Datei. Danach lässt sich das Plugin im Plugin Manager aus dem Repository installieren.
- **Lokal:** Python 3, JDK 17+ und Android SDK (Platform und Build-Tools) installieren, `ANDROID_HOME` setzen, dann `python3 tools/test.py` und `python3 tools/build.py` ausführen. Die ZIP-Datei aus `dist/` über **Plugin Manager → Developer Tools → Install from ZIP** installieren.

Danach das Plugin aktivieren und unter **Kalender** den Abfallkalender wählen.

## Öffnen

Aktionen: **Abfuhrplan ein- oder ausblenden**, **anzeigen**, **ausblenden** und **neu laden**. Du kannst sie per Geste, über den Drawer, über einen ESPHome-Button in Home Assistant oder als Dashboard-Link auslösen:

```text
ks://plugin/waste-schedule/toggle
```

Schließen per ✕, Zurück-Taste oder Tippen neben das Panel.

## Einstellungen

| Gruppe | Einstellung | Standard |
| --- | --- | --- |
| Kalender | Abfallkalender, Vorausschau, Aktualisieren alle | –, 28 Tage, 60 min |
| Gelbe Tonne / Restmüll / Papier / Biotonne | Name, Stichworte, Farbe | siehe oben |
| Panel | Überschrift, Darstellung, Position, Breite, Größe | Abfuhrplan, Kacheln, Unten, 600 dp, 100 % |
| Panel | Tonnen ohne Termin ausblenden, Auch über KS-Seiten anzeigen, Beim Start anzeigen | an, aus, aus |
| Erinnerung | Am Vortag automatisch einblenden, Ab | aus, 18 Uhr |

Die Erinnerung öffnet das Panel über dem Dashboard. Läuft gerade der Bildschirmschoner, siehst du das Panel, sobald er endet.

## Aufbau

```text
kiosk-satellite-plugin.json        Manifest
src/wasteschedule/
  WasteSchedulePlugin.java         Lebenszyklus, Abfrage, Aktualisierung, Erinnerung, Sensoren
  Pickups.java                     Stichwort-Zuordnung und nächste Abfuhr je Tonne
  Agenda.java                      Antwort von calendar.get_events lesen (wie bei „Kommende Termine“)
  BinIcon.java                     Die gezeichnete Mülltonne
  WastePanel.java                  Das Overlay (Kacheln oder Liste)
  Snapshot.java                    Inhalt des Panels
tests/                             Tests ohne Gerät
```

## Lizenz

Apache-2.0. SDK, Werkzeuge und Workflow stammen aus [jxlarrea/kiosk-satellite-plugins](https://github.com/jxlarrea/kiosk-satellite-plugins).
