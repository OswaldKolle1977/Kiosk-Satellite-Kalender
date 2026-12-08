// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import me.jxl.kiosk.plugins.KioskPlugin;
import me.jxl.kiosk.plugins.OverlaySpec;
import me.jxl.kiosk.plugins.PluginHost;

/**
 * Shows the events of a chosen Home Assistant calendar for the coming days as a card on Kiosk Satellite's native
 * dashboards and, on demand, in a native overlay. The events come from calendar.get_events through KS's own Home
 * Assistant connection, refresh on a schedule and whenever the calendar entity changes, and the next one is published
 * as a reading.
 */
public class UpcomingEventsPlugin implements KioskPlugin, EventsPanel.Listener {
    static final String OVERLAY = "events";
    /** The card data key, read by the card template as {@code data.agenda}. */
    static final String CARD_DATA = "agenda";
    /** Do not ask Home Assistant again within this time when only the entity nudges a refresh. */
    static final long MIN_REFRESH_GAP_MS = 20_000L;

    private PluginHost host;
    private ScheduledExecutorService clock;
    private EventsPanel panel;

    // Settings.
    private String calendar = "";
    private int days = 7;
    private int maxEvents = 25;
    private int refreshMinutes = 15;
    private String position = "Rechts";
    private int width = 420;
    private int textScale = 100;
    private boolean overPages;
    private String customTitle = "";

    // State.
    private boolean visible;
    private String calendarName = "";
    private String lastEntityState = "";
    private List<Agenda.Event> events = Collections.emptyList();
    private String error = "";
    private boolean loading;
    private boolean pending;
    private long lastFetch;
    private long generation;
    private String lastDay = "";
    private String lastNext;
    private int lastCount = -1;
    private String lastSpecKey = "";
    private Map<String, Object> lastCardData;

    /** The zone of the kiosk. A method so tests can pin it. */
    TimeZone zone() { return TimeZone.getDefault(); }

    /** The current time. A method so tests can pin it. */
    long now() { return System.currentTimeMillis(); }

    // ---- Lifecycle -------------------------------------------------------------------------------------------------

    @Override public synchronized void start(PluginHost host, Map<String, Object> settings) {
        this.host = host;
        panel = new EventsPanel(this, snapshot());
        configure(settings);
        clock = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "upcoming-events-clock");
            thread.setDaemon(true);
            return thread;
        });
        // A light tick each minute: refresh when due and redraw "Heute" and "Morgen" after midnight.
        clock.scheduleWithFixedDelay(this::tick, 60, 60, TimeUnit.SECONDS);
        if (Boolean.TRUE.equals(settings.get("showOnStart")) && !host.isHeadless()) show();
    }

    @Override public synchronized void configure(Map<String, Object> settings) {
        String nextCalendar = string(settings.get("calendar"));
        int previousDays = days;
        days = integer(settings.get("days"), 7, 1, 31);
        maxEvents = integer(settings.get("maxEvents"), 25, 1, 100);
        refreshMinutes = integer(settings.get("refreshMinutes"), 15, 1, 240);
        position = string(settings.get("position"));
        width = integer(settings.get("width"), 420, 240, 1200);
        textScale = integer(settings.get("textScale"), 100, 50, 200);
        overPages = Boolean.TRUE.equals(settings.get("overPages"));
        customTitle = string(settings.get("title")).trim();
        if (panel != null) panel.setTextScale(textScale);

        if (!nextCalendar.equals(calendar)) {
            if (!calendar.isEmpty()) host.unsubscribe("ha.entity." + calendar);
            calendar = nextCalendar;
            generation++;
            events = Collections.emptyList();
            error = "";
            calendarName = "";
            lastEntityState = "";
            loading = false;
            pending = false;
            lastFetch = 0;
            if (!calendar.isEmpty()) host.subscribe("ha.entity." + calendar);
        }
        // Only a new calendar or a longer window needs Home Assistant again. Everything else just draws.
        if (lastFetch == 0 || days > previousDays) refresh(true);
        else render();
        publish();
        // Position, width or text size may have changed: show the panel again with the new placement.
        if (visible) showOverlay(false);
    }

    @Override public synchronized void execute(String command, Map<String, Object> arguments) {
        switch (command) {
            case "show": show(); break;
            case "hide": hide(); break;
            case "toggle": if (visible) hide(); else show(); break;
            case "refresh": refresh(true); break;
            default: throw new IllegalArgumentException("Unknown command: " + command);
        }
    }

    @Override public synchronized void onEvent(String event, Map<String, Object> payload) {
        if (host == null) return;
        if ("overlay.closed".equals(event) && OVERLAY.equals(payload.get("key"))) {
            visible = false;
            return;
        }
        if (!calendar.isEmpty() && event.equals("ks.ha.entity." + calendar)) onCalendarState(payload);
    }

    @Override public synchronized void stop() {
        if (clock != null) clock.shutdownNow();
        clock = null;
        // KS has already revoked the host and removed the overlay and subscriptions.
        host = null;
        visible = false;
        generation++;
    }

    // ---- Commands and panel buttons --------------------------------------------------------------------------------

    synchronized void show() {
        if (host == null) return;
        visible = true;
        showOverlay(true);
        // Fresh data when the panel opens, unless it just came in.
        if (now() - lastFetch > 60_000L) refresh(true);
    }

    synchronized void hide() {
        if (host == null) return;
        visible = false;
        host.hideOverlay(OVERLAY);
    }

    @Override public void onClose() { hide(); }

    @Override public void onRefresh() { refresh(true); }

    @Override public void onOpenDay(String date) {
        PluginHost current;
        synchronized (this) {
            current = host;
            if (current == null) return;
            hide();
        }
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("view", "day");
        arguments.put("date", date);
        current.executeCommand("openCalendar", arguments, (ok, data, failure) -> {
            if (!ok) current.log("Kalender öffnen: " + failure);
        });
    }

    // ---- Home Assistant --------------------------------------------------------------------------------------------

    private void onCalendarState(Map<String, Object> payload) {
        Map<?, ?> attributes = Agenda.map(payload.get("attributes"));
        String name = Agenda.text(attributes.get("friendly_name"));
        boolean renamed = !name.equals(calendarName);
        calendarName = name;
        String status = Agenda.text(payload.get("status"));
        if ("missing".equals(status)) {
            error = "Die Entität " + calendar + " gibt es in Home Assistant nicht.";
            render();
            return;
        }
        // The calendar's state flips when an event starts or ends and its attributes follow the next event, so a
        // change means the list may be stale.
        String fingerprint = status + "|" + payload.get("state") + "|" + attributes.get("message") + "|"
            + attributes.get("start_time") + "|" + attributes.get("end_time");
        boolean changed = !fingerprint.equals(lastEntityState);
        lastEntityState = fingerprint;
        if (changed && "available".equals(status)) refresh(false);
        else if (renamed) render();
    }

    /** Asks Home Assistant for the events. {@code force} skips the short gap that guards against nudges. */
    synchronized void refresh(boolean force) {
        if (host == null) return;
        if (calendar.isEmpty()) {
            render();
            return;
        }
        if (!calendar.startsWith("calendar.")) {
            error = calendar + " ist keine Kalender-Entität. Bitte eine calendar.*-Entität wählen.";
            render();
            return;
        }
        long now = now();
        if (loading) {
            pending = true;
            return;
        }
        if (!force && now - lastFetch < MIN_REFRESH_GAP_MS) return;
        loading = true;
        lastFetch = now;
        final long asked = generation;
        final String entity = calendar;
        TimeZone zone = zone();

        Map<String, Object> serviceData = new LinkedHashMap<>();
        serviceData.put("start_date_time", Agenda.iso(now, zone));
        serviceData.put("end_date_time", Agenda.iso(Agenda.startOfDay(now, days, zone), zone));
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "call_service");
        message.put("domain", "calendar");
        message.put("service", "get_events");
        message.put("service_data", serviceData);
        message.put("target", Collections.singletonMap("entity_id", entity));
        message.put("return_response", true);
        render();
        host.haCall(message, (ok, data, failure) -> onEvents(asked, entity, ok, data, failure));
    }

    private synchronized void onEvents(long asked, String entity, boolean ok, Object data, String failure) {
        if (host == null || asked != generation || !entity.equals(calendar)) return;
        loading = false;
        if (ok) {
            events = Agenda.parse(data, entity, zone());
            error = "";
            host.status(statusLine(), false);
        } else {
            error = explain(failure);
            host.status(error, true);
        }
        render();
        publish();
        if (pending) {
            pending = false;
            refresh(true);
        }
    }

    private String explain(String failure) {
        String text = failure == null ? "" : failure;
        if (text.startsWith("not_configured")) return "Kiosk Satellite ist nicht mit Home Assistant verbunden.";
        if (text.startsWith("unreachable") || text.startsWith("connection_lost") || text.startsWith("timeout"))
            return "Home Assistant ist gerade nicht erreichbar.";
        if (text.startsWith("too_large")) return "Zu viele Termine für eine Antwort. Bitte weniger Tage wählen.";
        if (text.startsWith("auth_invalid")) return "Home Assistant hat den Zugang von Kiosk Satellite abgelehnt.";
        return "Termine konnten nicht geladen werden: " + text;
    }

    // ---- Clock -----------------------------------------------------------------------------------------------------

    synchronized void tick() {
        if (host == null) return;
        long now = now();
        String today = Agenda.dayKey(now, zone());
        boolean newDay = !today.equals(lastDay);
        if (newDay || now - lastFetch >= refreshMinutes * 60_000L) refresh(true);
        else {
            // Events that ended drop off the list.
            render();
            publish();
        }
    }

    // ---- Output ----------------------------------------------------------------------------------------------------

    private void render() {
        Snapshot snapshot = snapshot();
        if (panel != null) panel.update(snapshot);
        publishCard(snapshot);
    }

    /** Hands what the panel shows to the native dashboard card, only when it changed. */
    private void publishCard(Snapshot snapshot) {
        if (host == null) return;
        Map<String, Object> data = cardData(snapshot);
        if (data.equals(lastCardData)) return;
        try {
            host.publishCardData(CARD_DATA, data);
            lastCardData = data;
        } catch (UnsupportedOperationException | LinkageError olderRelease) {
            // Kiosk Satellite releases without native dashboard cards: the overlay still works.
        }
    }

    static Map<String, Object> cardData(Snapshot snapshot) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", snapshot.title);
        data.put("subtitle", snapshot.subtitle);
        data.put("message", snapshot.message);
        data.put("error", snapshot.error);
        List<Object> days = new ArrayList<>();
        for (Agenda.Day day : snapshot.days) {
            List<Object> rows = new ArrayList<>();
            for (Agenda.Row row : day.rows) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("time", row.time);
                item.put("summary", clip(row.summary));
                item.put("location", clip(row.location));
                item.put("ongoing", row.ongoing);
                rows.add(item);
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("label", day.label);
            entry.put("date", day.date);
            entry.put("rows", rows);
            days.add(entry);
        }
        data.put("days", days);
        return data;
    }

    /** Card data strings are limited to 4096 characters. Calendar titles never need that many. */
    private static String clip(String text) {
        return text.length() > 300 ? text.substring(0, 300) : text;
    }

    Snapshot snapshot() {
        String title = !customTitle.isEmpty() ? customTitle : !calendarName.isEmpty() ? calendarName : "Kommende Termine";
        String range = days == 1 ? "Heute" : "Nächste " + days + " Tage";
        if (calendar.isEmpty()) return Snapshot.message(title, range, "Bitte in den Plugin-Einstellungen einen Kalender wählen.", false);
        if (!error.isEmpty()) return Snapshot.message(title, range, error, true);
        if (lastFetch == 0 || (loading && events.isEmpty())) return Snapshot.message(title, range, "Termine werden geladen …", false);
        long now = now();
        lastDay = Agenda.dayKey(now, zone());
        List<Agenda.Day> list = Agenda.days(events, now, days, maxEvents, zone());
        String subtitle = range + " · " + Agenda.clock(lastFetch, zone());
        if (list.isEmpty()) {
            String empty = days == 1 ? "Heute stehen keine Termine mehr an." : "Keine Termine in den nächsten " + days + " Tagen.";
            return Snapshot.message(title, subtitle, empty, false);
        }
        return new Snapshot(title, subtitle, list, "", false);
    }

    private String statusLine() {
        int count = Agenda.count(Agenda.days(events, now(), days, Integer.MAX_VALUE, zone()));
        return count + (count == 1 ? " Termin" : " Termine") + " in " + (days == 1 ? "1 Tag" : days + " Tagen") + ", aktualisiert " + Agenda.clock(now(), zone());
    }

    /** The next event and the number of events as readings, which ESPHome can also hand to Home Assistant. */
    private void publish() {
        if (host == null) return;
        if (calendar.isEmpty() || lastFetch == 0 || !error.isEmpty()) {
            if (lastNext != null) {
                host.removeTextSensor("next_event");
                host.removeSensor("event_count");
                lastNext = null;
                lastCount = -1;
            }
            return;
        }
        long now = now();
        String next = Agenda.next(events, now, days, zone());
        int count = Agenda.count(Agenda.days(events, now, days, Integer.MAX_VALUE, zone()));
        if (!next.equals(lastNext)) {
            host.publishTextSensor("next_event", "Nächster Termin", next.isEmpty() ? "Keiner" : next);
            lastNext = next;
        }
        if (count != lastCount) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("unit", "Termine");
            metadata.put("stateClass", "measurement");
            host.publishSensor("event_count", "Kommende Termine", metadata, (double) count);
            lastCount = count;
        }
    }

    private void showOverlay(boolean animate) {
        if (host == null || host.isHeadless()) return;
        String anchor = "Links".equals(position) ? OverlaySpec.LEFT
            : "Mitte".equals(position) ? OverlaySpec.CENTER : OverlaySpec.RIGHT;
        String specKey = anchor + width + overPages + textScale;
        boolean replace = !specKey.equals(lastSpecKey);
        lastSpecKey = specKey;
        if (!replace && !animate) return;
        OverlaySpec spec = OverlaySpec.at(anchor).size(width, OverlaySpec.WRAP).inset(16).closeOnBack(true);
        try {
            spec.closeOnOutsideTouch(true)
                .enter(OverlaySpec.CENTER.equals(anchor) ? OverlaySpec.SCALE : OverlaySpec.SLIDE)
                .exit(OverlaySpec.FADE);
            if (overPages) spec.layer(OverlaySpec.LAYER_VIEWS);
        } catch (LinkageError olderRelease) {
            // Kiosk Satellite releases without transitions or layers show the panel plainly.
        }
        panel.update(snapshot());
        host.showOverlay(OVERLAY, spec, panel);
    }

    // ---- Settings helpers ------------------------------------------------------------------------------------------

    private static String string(Object value) {
        return value instanceof String ? (String) value : "";
    }

    private static int integer(Object value, int fallback, int min, int max) {
        int number = value instanceof Number ? (int) Math.round(((Number) value).doubleValue()) : fallback;
        return Math.max(min, Math.min(max, number));
    }
}
