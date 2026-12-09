// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import me.jxl.kiosk.plugins.KioskPlugin;
import me.jxl.kiosk.plugins.OverlaySpec;
import me.jxl.kiosk.plugins.PluginHost;

/**
 * Shows the events of any number of Home Assistant calendars for the coming days, merged into one list sorted by time,
 * as a card on Kiosk Satellite's native dashboards and, on demand, in a native overlay. The events come from
 * calendar.get_events through KS's own Home Assistant connection, one calendar after the other, and refresh on a
 * schedule and whenever one of the calendar entities changes. The next event is published as a reading.
 */
public class UpcomingEventsPlugin implements KioskPlugin, EventsPanel.Listener, DetailPanel.Listener,
        AgendaRenderer.Source {
    static final String OVERLAY = "events";
    /** The popup with one event's details. */
    static final String DETAILS = "details";
    /** The card data key, read by the card template as {@code data.agenda}. */
    static final String CARD_DATA = "agenda";
    /** The texture renderer that draws the card's scrolling list. */
    static final String RENDERER = "agenda";
    /** KS follows at most 16 entities per plugin. */
    static final int MAX_CALENDARS = 16;
    /** Do not ask Home Assistant again within this time when only an entity nudges a refresh. */
    static final long MIN_REFRESH_GAP_MS = 20_000L;

    private PluginHost host;
    private ScheduledExecutorService clock;
    private EventsPanel panel;
    private DetailPanel detailPanel;
    /** The rows the dashboard card draws, read by its renderer on the card render thread. */
    private volatile List<Agenda.Item> cardItems = Collections.emptyList();

    // Settings.
    private List<String> calendars = Collections.emptyList();
    private Map<String, String> colors = Collections.emptyMap();
    private int days = 7;
    private int maxEvents = 25;
    private int refreshMinutes = 15;
    private String position = "Rechts";
    private int width = 420;
    private int textScale = 100;
    private boolean overPages;
    private boolean showColors = true;
    private String customTitle = "";

    // State, per calendar entity.
    private final Map<String, List<Agenda.Event>> results = new HashMap<>();
    private final Map<String, String> errors = new LinkedHashMap<>();
    private final Map<String, String> names = new HashMap<>();
    private final Map<String, String> fingerprints = new HashMap<>();
    // State of the current round of requests.
    private final Deque<String> queue = new ArrayDeque<>();
    private String roundStart = "";
    private String roundEnd = "";
    private boolean loading;
    private boolean pending;
    private long lastFetch;
    private long generation;
    // Output.
    private boolean visible;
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
        detailPanel = new DetailPanel(this);
        try {
            host.publishCardRenderer(RENDERER, (surface, args) -> new AgendaRenderer(this, surface, args));
        } catch (UnsupportedOperationException | LinkageError olderRelease) {
            // Kiosk Satellite releases without texture cards: the panel still works.
        }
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
        List<String> nextCalendars = new ArrayList<>();
        Map<String, String> nextColors = new HashMap<>();
        Object rows = settings.get("calendars");
        if (rows instanceof List) {
            for (Object row : (List<?>) rows) {
                Map<?, ?> fields = Agenda.map(row);
                String entity = Agenda.text(fields.get("entity")).trim();
                if (entity.isEmpty() || nextCalendars.contains(entity) || nextCalendars.size() >= MAX_CALENDARS) continue;
                nextCalendars.add(entity);
                String color = Agenda.text(fields.get("color"));
                if (color.matches("#[0-9a-fA-F]{6}")) nextColors.put(entity, color.toUpperCase(Locale.ROOT));
            }
        }
        int previousDays = days;
        days = integer(settings.get("days"), 7, 1, 50);
        // The card draws at most 50 rows.
        maxEvents = integer(settings.get("maxEvents"), 25, 1, 50);
        refreshMinutes = integer(settings.get("refreshMinutes"), 15, 1, 240);
        position = string(settings.get("position"));
        width = integer(settings.get("width"), 420, 240, 1200);
        textScale = integer(settings.get("textScale"), 100, 50, 200);
        overPages = Boolean.TRUE.equals(settings.get("overPages"));
        showColors = !Boolean.FALSE.equals(settings.get("showColors"));
        customTitle = string(settings.get("title")).trim();
        colors = nextColors;
        if (panel != null) {
            panel.setTextScale(textScale);
            panel.setShowColors(showColors);
        }
        if (detailPanel != null) detailPanel.setTextScale(textScale);

        boolean added = false;
        if (!nextCalendars.equals(calendars)) {
            for (String entity : calendars) {
                if (nextCalendars.contains(entity)) continue;
                host.unsubscribe("ha.entity." + entity);
                results.remove(entity);
                errors.remove(entity);
                names.remove(entity);
                fingerprints.remove(entity);
            }
            for (String entity : nextCalendars) {
                if (calendars.contains(entity)) continue;
                added = true;
                host.subscribe("ha.entity." + entity);
            }
            calendars = nextCalendars;
            // A calendar removed while its turn is still to come is not asked any more.
            queue.retainAll(nextCalendars);
            if (added) {
                // A new calendar needs a new round. Answers of the round under way are dropped.
                generation++;
                queue.clear();
                loading = false;
                pending = false;
            }
        }
        // Only a new calendar or a longer window needs Home Assistant again. Everything else just draws.
        if (added || lastFetch == 0 || days > previousDays) refresh(true);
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
            case "details": showDetails(firstArgument(arguments)); break;
            default: throw new IllegalArgumentException("Unknown command: " + command);
        }
    }

    @Override public synchronized void onEvent(String event, Map<String, Object> payload) {
        if (host == null) return;
        if ("overlay.closed".equals(event) && OVERLAY.equals(payload.get("key"))) {
            visible = false;
            return;
        }
        if (!event.startsWith("ks.ha.entity.")) return;
        String entity = event.substring("ks.ha.entity.".length());
        if (calendars.contains(entity)) onCalendarState(entity, payload);
    }

    @Override public synchronized void stop() {
        if (clock != null) clock.shutdownNow();
        clock = null;
        // KS has already revoked the host and removed the overlay and subscriptions.
        host = null;
        visible = false;
        generation++;
        queue.clear();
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

    @Override public void onSelect(String key) { showDetails(key); }

    @Override public List<Agenda.Item> cardItems() { return cardItems; }

    @Override public void onCardTap(String key) { showDetails(key); }

    @Override public synchronized void onCloseDetails() {
        if (host != null) host.hideOverlay(DETAILS);
    }

    /**
     * Opens the popup for the event with this key, from a tap in the panel or on the dashboard card. Without a key,
     * or for one that is gone, the next event.
     */
    synchronized void showDetails(String key) {
        if (host == null || host.isHeadless()) return;
        List<Agenda.Item> items = Agenda.items(merged(), now(), days, Integer.MAX_VALUE, zone(), colors);
        if (items.isEmpty()) return;
        Agenda.Item chosen = items.get(0);
        for (Agenda.Item item : items) {
            if (item.key.equals(key)) {
                chosen = item;
                break;
            }
        }
        String name = names.get(chosen.source);
        String calendar = name != null && !name.isEmpty() ? name : chosen.source;
        detailPanel.update(new DetailPanel.Detail(calendar, chosen.color, chosen.summary, chosen.when, chosen.relative,
            chosen.location, chosen.description, chosen.date));
        OverlaySpec spec = OverlaySpec.at(OverlaySpec.CENTER).size(Math.max(width, 560), OverlaySpec.WRAP).inset(24)
            .closeOnBack(true);
        try {
            spec.closeOnOutsideTouch(true).enter(OverlaySpec.SCALE).exit(OverlaySpec.FADE);
            if (overPages) spec.layer(OverlaySpec.LAYER_VIEWS);
        } catch (LinkageError olderRelease) {
            // Kiosk Satellite releases without transitions or layers show the popup plainly.
        }
        host.showOverlay(DETAILS, spec, detailPanel);
    }

    private static String firstArgument(Map<String, Object> arguments) {
        Object args = arguments == null ? null : arguments.get("args");
        if (args instanceof List && !((List<?>) args).isEmpty()) {
            String key = String.valueOf(((List<?>) args).get(0));
            if (key.matches("[0-9a-f]{1,16}")) return key;
        }
        return "";
    }

    @Override public void onOpenDay(String date) {
        PluginHost current;
        synchronized (this) {
            current = host;
            if (current == null) return;
            current.hideOverlay(DETAILS);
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

    private void onCalendarState(String entity, Map<String, Object> payload) {
        Map<?, ?> attributes = Agenda.map(payload.get("attributes"));
        String name = Agenda.text(attributes.get("friendly_name"));
        boolean renamed = !name.equals(names.get(entity));
        names.put(entity, name);
        String status = Agenda.text(payload.get("status"));
        if ("missing".equals(status)) {
            errors.put(entity, "Die Entität " + entity + " gibt es in Home Assistant nicht.");
            results.remove(entity);
            render();
            publish();
            return;
        }
        // A calendar's state flips when an event starts or ends and its attributes follow the next event, so a
        // change means the list may be stale.
        String fingerprint = status + "|" + payload.get("state") + "|" + attributes.get("message") + "|"
            + attributes.get("start_time") + "|" + attributes.get("end_time");
        boolean changed = !fingerprint.equals(fingerprints.get(entity));
        fingerprints.put(entity, fingerprint);
        if (changed && "available".equals(status)) refresh(false);
        else if (renamed) render();
    }

    /**
     * Asks Home Assistant for the events of every calendar, one after the other, since KS takes at most eight requests
     * at a time. {@code force} skips the short gap that guards against nudges.
     */
    synchronized void refresh(boolean force) {
        if (host == null) return;
        if (calendars.isEmpty()) {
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
        TimeZone zone = zone();
        roundStart = Agenda.iso(now, zone);
        roundEnd = Agenda.iso(Agenda.startOfDay(now, days, zone), zone);
        queue.clear();
        queue.addAll(calendars);
        render();
        fetchNext(generation);
    }

    private synchronized void fetchNext(long asked) {
        if (host == null || asked != generation) return;
        String entity = queue.poll();
        if (entity == null) {
            finishRound();
            return;
        }
        if (!entity.startsWith("calendar.")) {
            errors.put(entity, entity + " ist keine Kalender-Entität.");
            results.remove(entity);
            fetchNext(asked);
            return;
        }
        Map<String, Object> serviceData = new LinkedHashMap<>();
        serviceData.put("start_date_time", roundStart);
        serviceData.put("end_date_time", roundEnd);
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "call_service");
        message.put("domain", "calendar");
        message.put("service", "get_events");
        message.put("service_data", serviceData);
        message.put("target", Collections.singletonMap("entity_id", entity));
        message.put("return_response", true);
        host.haCall(message, (ok, data, failure) -> onEvents(asked, entity, ok, data, failure));
    }

    private synchronized void onEvents(long asked, String entity, boolean ok, Object data, String failure) {
        if (host == null || asked != generation) return;
        if (calendars.contains(entity)) {
            if (ok) {
                results.put(entity, Agenda.parse(data, entity, zone()));
                errors.remove(entity);
            } else {
                // No stale events beside a note that the calendar is missing.
                results.remove(entity);
                errors.put(entity, explain(failure));
            }
        }
        fetchNext(asked);
    }

    private void finishRound() {
        loading = false;
        host.status(statusLine(), allFailed());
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

    /** The events of all chosen calendars that answered, sorted by time. */
    private List<Agenda.Event> merged() {
        List<Agenda.Event> all = new ArrayList<>();
        for (String entity : calendars) {
            List<Agenda.Event> events = results.get(entity);
            if (events != null) all.addAll(events);
        }
        Collections.sort(all);
        return all;
    }

    /** Whether no chosen calendar answered and at least one failed. */
    private boolean allFailed() {
        if (errors.isEmpty()) return false;
        for (String entity : calendars) if (results.containsKey(entity)) return false;
        return true;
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
        cardItems = snapshot.items;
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
        data.put("summary", snapshot.summary);
        data.put("message", snapshot.message);
        data.put("error", snapshot.error);
        List<Object> items = new ArrayList<>();
        for (Agenda.Item item : snapshot.items) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", item.key);
            entry.put("day", item.day);
            entry.put("date", item.date);
            entry.put("time", item.time);
            entry.put("summary", clip(item.summary));
            entry.put("detail", clip(item.detail));
            entry.put("color", item.color);
            entry.put("all_day", item.allDay);
            entry.put("ongoing", item.ongoing);
            entry.put("next", item.next);
            entry.put("next_label", item.nextLabel);
            items.add(entry);
        }
        data.put("items", items);
        // Changes with the rows, so the card's renderer draws them again.
        data.put("rev", items.hashCode());
        return data;
    }

    /** Card data strings are limited to 4096 characters. Calendar titles never need that many. */
    private static String clip(String text) {
        return text.length() > 300 ? text.substring(0, 300) : text;
    }

    Snapshot snapshot() {
        String single = calendars.size() == 1 ? names.get(calendars.get(0)) : null;
        String title = !customTitle.isEmpty() ? customTitle
            : single != null && !single.isEmpty() ? single : "Kommende Termine";
        String range = days == 1 ? "heute" : "in " + days + " Tagen";
        if (calendars.isEmpty()) return Snapshot.message(title, "", "Bitte in den Plugin-Einstellungen mindestens einen Kalender hinzufügen.", false);
        if (lastFetch == 0 || (loading && results.isEmpty() && errors.isEmpty()))
            return Snapshot.message(title, "", "Termine werden geladen …", false);
        if (allFailed()) {
            String first = errors.values().iterator().next();
            String message = calendars.size() == 1 ? first : "Keiner der Kalender konnte geladen werden. " + first;
            return Snapshot.message(title, "", message, true);
        }
        long now = now();
        lastDay = Agenda.dayKey(now, zone());
        List<Agenda.Event> events = merged();
        int total = Agenda.items(events, now, days, Integer.MAX_VALUE, zone(), null).size();
        List<Agenda.Item> list = Agenda.items(events, now, days, maxEvents, zone(), colors);
        String summary = total + (total == 1 ? " Termin " : " Termine ") + range;
        int failed = 0;
        for (String entity : calendars) if (errors.containsKey(entity)) failed++;
        if (failed > 0) summary += " · " + failed + (failed == 1 ? " Kalender fehlt" : " Kalender fehlen");
        if (list.isEmpty()) {
            String empty = days == 1 ? "Heute stehen keine Termine mehr an." : "Keine Termine in den nächsten " + days + " Tagen.";
            return Snapshot.message(title, summary, empty, false);
        }
        return new Snapshot(title, summary, list, "", false);
    }

    private String statusLine() {
        int count = Agenda.items(merged(), now(), days, Integer.MAX_VALUE, zone(), null).size();
        String line = count + (count == 1 ? " Termin" : " Termine") + " aus " + calendars.size()
            + (calendars.size() == 1 ? " Kalender" : " Kalendern") + " in " + (days == 1 ? "1 Tag" : days + " Tagen")
            + ", aktualisiert " + Agenda.clock(now(), zone());
        for (Map.Entry<String, String> error : errors.entrySet()) {
            if (calendars.contains(error.getKey())) line += "\n" + error.getKey() + ": " + error.getValue();
        }
        return line;
    }

    /** The next event and the number of events as readings, which ESPHome can also hand to Home Assistant. */
    private void publish() {
        if (host == null) return;
        if (calendars.isEmpty() || lastFetch == 0 || allFailed()) {
            if (lastNext != null) {
                host.removeTextSensor("next_event");
                host.removeSensor("event_count");
                lastNext = null;
                lastCount = -1;
            }
            return;
        }
        long now = now();
        List<Agenda.Event> events = merged();
        String next = Agenda.next(events, now, days, zone());
        int count = Agenda.items(events, now, days, Integer.MAX_VALUE, zone(), null).size();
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
