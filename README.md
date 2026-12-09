# Kommende Termine – Plugin für Kiosk Satellite

Zeigt die Termine der nächsten Tage (Standard: 7) aus **beliebig vielen Home-Assistant-Kalendern**, zusammen nach Zeit sortiert, als **eigene Karte auf dem Native Dashboard** von Kiosk Satellite und auf Wunsch als Panel über jedem Dashboard.

- **Dashboard-Karte „Termine“:** passt sich dem Skin des Native Dashboards an, Kopfzeile, Ort und Farbpunkte lassen sich pro Karte ausblenden
- **Scrollen in der Karte:** Passen nicht alle Termine in die Karte, lässt sich die Liste mit dem Finger scrollen. Ein schmaler Balken rechts zeigt die Position.
- **Mehrere Kalender** über „Kalender hinzufügen“ in den Plugin-Einstellungen, bis zu 16 (jede `calendar.*`-Entität: Google, CalDAV, Local Calendar, Abfallkalender …)
- **Farbe je Kalender:** ein farbiger Punkt vor jedem Termin zeigt, aus welchem Kalender er stammt (abschaltbar)
- **Robust:** Ist ein Kalender nicht erreichbar, erscheinen die Termine der anderen trotzdem, mit dem Hinweis „1 Kalender fehlt“
- **Eine gemeinsame Liste**, nach Zeit sortiert, eine Zeile pro Termin: links der Tag („Heute“, „Morgen“, „Übermorgen“, „Do 24.12.“) und groß die Uhrzeit oder „ganztägig“, rechts der Titel mit Ort darunter
- **Als Nächstes:** Der nächste Termin ist hervorgehoben und trägt „Als Nächstes · in 2 Tagen“ bzw. „Läuft gerade“. Oben rechts steht, wie viele Termine anstehen.
- Ganztägige und mehrtägige Termine („bis So 13.12.“) und Termine über Mitternacht
- **Aktualisiert sich selbst**: im eingestellten Intervall, nach Mitternacht, beim Öffnen des Panels und sobald sich eine der Kalender-Entitäten ändert
- **Tippen auf einen Termin** – auf der Karte oder im Panel – öffnet ein Popup mit den Details: Kalender, Titel, „Wann“ mit vollem Datum und Uhrzeit sowie „in 2 Tagen“, dazu Ort und Notiz. Von dort führt „Im Kalender öffnen“ in den Kalender von Kiosk Satellite.
- Stellt **„Nächster Termin“** und **„Kommende Termine“** (Anzahl) als Readings bereit; mit ESPHome landen sie auch als Sensoren in Home Assistant
- Passt sich dem hellen und dunklen Theme von Kiosk Satellite an

Die Termine kommen über die Aktion `calendar.get_events` und die bestehende Home-Assistant-Verbindung von Kiosk Satellite. Das Plugin bekommt kein Token zu sehen.

## Voraussetzungen

- Kiosk Satellite **2026.12.3** oder neuer (Native-Dashboard-Karten)
- In Kiosk Satellite eingerichtete Home-Assistant-Verbindung
- Mindestens eine Kalender-Entität in Home Assistant

## Installieren

Jeder Push auf `main` baut das Plugin mit GitHub Actions. Gibt es für die Version im Manifest noch kein Release, veröffentlicht der Workflow es selbst (z. B. `v1.0.0`) und hängt die installierbare ZIP-Datei an.

- **Aus dem Repository:** Im Plugin Manager von Kiosk Satellite dieses Repository angeben. So bekommst du auch Updates.
- **Als ZIP:** Unter *Releases* die Datei `upcoming-events-<version>.zip` herunterladen und über **Plugin Manager → Developer Tools → Install from ZIP** installieren. Achtung: Die automatisch angebotene „Source code (zip)“ ist **nicht** das Plugin.

Danach das Plugin aktivieren und in den Einstellungen unter **Kalender** mit **Kalender hinzufügen** die gewünschten Kalender wählen und ihnen je eine Farbe geben.

**Update von Version 1.0.x:** Die frühere Einzelauswahl wurde durch die Liste ersetzt. Nach dem Update die Kalender einmal neu hinzufügen.

## Karte aufs Native Dashboard legen

1. Native Dashboard bearbeiten und **Karte hinzufügen** wählen.
2. Unter *Information* die Karte **Termine** wählen. Sie startet 6 Spalten breit und 6 Reihen hoch, größer passen mehr Termine hinein.
3. In den Karteneinstellungen bei Bedarf *Überschrift*, *Kopfzeile anzeigen*, *Ort und Zusatz anzeigen* und *Farbe je Kalender anzeigen* ändern.

Die Karte zeigt immer die Kalender aus den Plugin-Einstellungen. *Farbe je Kalender anzeigen* blendet die Farbpunkte auf der Karte aus. Termine, die nicht mehr in die Karte passen, erreichst du durch Scrollen. *Höchstens anzeigen* in den Plugin-Einstellungen begrenzt die Anzahl.

Für eine neue Version `version` in `kiosk-satellite-plugin.json` erhöhen und pushen.

Lokal bauen: `python3 tools/fetch_sdk.py` holt SDK und Build-Werkzeuge, danach `python3 tools/test.py` und `python3 tools/build.py` (braucht JDK 17+ und ein Android SDK mit `ANDROID_HOME`).

## Panel öffnen

Das Panel hat vier Aktionen: **Termine ein- oder ausblenden**, **Termine anzeigen**, **Termine ausblenden** und **Termine neu laden**. Dazu kommt **Termindetails anzeigen**, das ohne weitere Angabe das Popup des nächsten Termins öffnet.

- **Geste:** Gestures → *Run a plugin action* → Kommende Termine → *Termine ein- oder ausblenden*
- **Drawer:** auf der Plugin-Seite die Aktion für den Drawer freigeben
- **Home Assistant:** auf der Plugin-Seite die Aktion als ESPHome-Button freigeben, dann z. B. per Automation öffnen
- **Dashboard-Button:** als Kiosk-Link (siehe *Dashboard Links* in der Kiosk-Satellite-Doku), die Plugin-Seite zeigt ihn auch zum Kopieren an:

  ```text
  ks://plugin/upcoming-events/toggle
  ```

Schließen per ✕, Zurück-Taste oder Tippen neben das Panel.

## Einstellungen

| Gruppe | Einstellung | Standard | Bedeutung |
| --- | --- | --- | --- |
| Kalender | Kalender | – | Liste der `calendar.*`-Entitäten (bis zu 16), je mit Farbe |
| Kalender | Farbe je Kalender anzeigen | an | Farbpunkt vor jedem Termin im Panel |
| Kalender | Zeitraum | 7 Tage | Heute plus die folgenden Tage (1–50), oben rechts steht z. B. „4 Termine in 50 Tagen“ |
| Kalender | Höchstens anzeigen | 25 | Obergrenze an Terminen in Panel und Karte (bis 50) |
| Kalender | Aktualisieren alle | 15 min | Zusätzlich zu den automatischen Aktualisierungen |
| Panel | Überschrift | leer | Leer = Name des Kalenders, bei mehreren „Kommende Termine“ |
| Panel | Position | Rechts | Rechts, Links oder Mitte |
| Panel | Breite | 420 dp | 280–800 dp |
| Panel | Textgröße | 100 % | 70–160 % |
| Panel | Auch über KS-Seiten anzeigen | aus | Panel bleibt über Kalender, Kameraansicht usw. |
| Panel | Beim Start anzeigen | aus | Panel öffnet sich beim Start des Plugins |

## Aufbau

```text
kiosk-satellite-plugin.json         Manifest: Einstellungen, Aktionen, Readings
src/upcomingevents/
  UpcomingEventsPlugin.java         Lebenszyklus, Abfrage aller Kalender nacheinander, Aktualisierung, Readings
  Agenda.java                       Antworten von calendar.get_events lesen, zusammenführen, als Zeilen aufbereiten
  EventsPanel.java                  Das native Overlay (Android-Views im Kiosk-Satellite-Theme)
  DetailPanel.java                  Das Popup mit den Details eines Termins
  Snapshot.java                     Unveränderlicher Inhalt von Karte und Panel
  AgendaRenderer.java               Zeichnet die scrollbare Terminliste der Dashboard-Karte
  Scroller.java                     Scrollen und Tippen in der Karte
assets/cards/agenda.json            Vorlage der Dashboard-Karte
tests/                              Tests ohne Gerät (python3 tools/test.py)
tools/fetch_sdk.py                  Holt SDK und Build-Werkzeuge (festgelegter Stand)
tools/test.py                       Führt die Tests aus
.github/workflows/build.yml         Baut das Plugin und veröffentlicht das Release
```

## Lizenz

Apache-2.0 (siehe `LICENSE`). SDK und Build-Werkzeuge holt `tools/fetch_sdk.py` beim Bauen aus [jxlarrea/kiosk-satellite-plugins](https://github.com/jxlarrea/kiosk-satellite-plugins) (ebenfalls Apache-2.0).
