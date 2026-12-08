// SPDX-License-Identifier: Apache-2.0
package wasteschedule;

import java.util.ArrayList;
import java.util.Calendar;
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
 * Shows the next pickup of each bin (yellow, black, blue, brown) from a Home Assistant waste calendar in a native
 * overlay. Events are matched to bins by keywords, everything else in the calendar is ignored. Optionally the panel
 * opens by itself on the evening before a pickup.
 */
public class WasteSchedulePlugin implements KioskPlugin, WastePanel.Listener {
    static final String OVERLAY = "bins";
    static final String[] BINS = {"yellow", "black", "blue", "brown"};
    static final String[] NAMES = {"Gelbe Tonne", "Restmüll", "Papier", "Biotonne"};
    static final int[] COLORS = {0xFFF2C200, 0xFF424242, 0xFF1E63D6, 0xFF8B5A2B};
    static final long MIN_REFRESH_GAP_MS = 20_000L;

    private PluginHost host;
    private ScheduledExecutorService clock;
    private WastePanel panel;

    // Settings.
    private String calendar = "";
    private int lookahead = 28;
    private int refreshMinutes = 60;
    private List<Pickups.Bin> bins = Collections.emptyList();
    private String title = "Abfuhrplan";
    private boolean tiles = true;
    private String position = "Unten";
    private int width = 600;
    private int scale = 100;
    private boolean hideEmpty = true;
    private boolean overPages;
    private boolean remind;
    private int remindHour = 18;

    // State.
    private boolean visible;
    private String lastEntityState = "";
    private List<Agenda.Event> events = Collections.emptyList();
    private String error = "";
    private boolean loading;
    private boolean pending;
    private long lastFetch;
    private long generation;
    private String lastDay = "";
    private String remindedFor = "";
    private String lastSpecKey = "";
    private final Map<String, Object> published = new LinkedHashMap<>();

    TimeZone zone() { return TimeZone.getDefault(); }

    long now() { return System.currentTimeMillis(); }

    // ---- Lifecycle -------------------------------------------------------------------------------------------------

    @Override public synchronized void start(PluginHost host, Map<String, Object> settings) {
        this.host = host;
        panel = new WastePanel(this, snapshot());
        configure(settings);
        clock = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "waste-schedule-clock");
            thread.setDaemon(true);
            return thread;
        });
        clock.scheduleWithFixedDelay(this::tick, 60, 60, TimeUnit.SECONDS);
        if (Boolean.TRUE.equals(settings.get("showOnStart"))) show();
    }

    @Override public synchronized void configure(Map<String, Object> settings) {
        String nextCalendar = string(settings.get("calendar"));
        int previousLookahead = lookahead;
        lookahead = integer(settings.get("lookahead"), 28, 1, 90);
        refreshMinutes = integer(settings.get("refreshMinutes"), 60, 5, 1440);
        List<Pickups.Bin> nextBins = new ArrayList<>();
        for (int i = 0; i < BINS.length; i++) {
            String key = BINS[i];
            String name = string(settings.get(key + "Name")).trim();
            String keywords = string(settings.get(key + "Keywords"));
            // A bin without keywords is switched off.
            if (keywords.trim().isEmpty()) continue;
            nextBins.add(new Pickups.Bin(key, name.isEmpty() ? NAMES[i] : name,
                Pickups.parseColor(string(settings.get(key + "Color")), COLORS[i]), keywords));
        }
        bins = nextBins;
        String nextTitle = string(settings.get("title")).trim();
        title = nextTitle.isEmpty() ? "Abfuhrplan" : nextTitle;
        tiles = !"Liste".equals(settings.get("layout"));
        position = string(settings.get("position"));
        width = integer(settings.get("width"), 600, 240, 1600);
        scale = integer(settings.get("textScale"), 100, 50, 200);
        hideEmpty = !Boolean.FALSE.equals(settings.get("hideEmpty"));
        overPages = Boolean.TRUE.equals(settings.get("overPages"));
        remind = Boolean.TRUE.equals(settings.get("remind"));
        remindHour = integer(settings.get("remindHour"), 18, 0, 23);
        if (panel != null) panel.setScale(scale);

        if (!nextCalendar.equals(calendar)) {
            if (!calendar.isEmpty()) host.unsubscribe("ha.entity." + calendar);
            calendar = nextCalendar;
            generation++;
            events = Collections.emptyList();
            error = "";
            lastEntityState = "";
            loading = false;
            pending = false;
            lastFetch = 0;
            if (!calendar.isEmpty()) host.subscribe("ha.entity." + calendar);
        }
        if (lastFetch == 0 || lookahead > previousLookahead) refresh(true);
        else render();
        publish();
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
        if (calendar.isEmpty() || !event.equals("ks.ha.entity." + calendar)) return;
        String status = Agenda.text(payload.get("status"));
        if ("missing".equals(status)) {
            error = "Die Entität " + calendar + " gibt es in Home Assistant nicht.";
            render();
            return;
        }
        Map<?, ?> attributes = Agenda.map(payload.get("attributes"));
        String fingerprint = status + "|" + payload.get("state") + "|" + attributes.get("message") + "|" + attributes.get("start_time");
        boolean changed = !fingerprint.equals(lastEntityState);
        lastEntityState = fingerprint;
        if (changed && "available".equals(status)) refresh(false);
    }

    @Override public synchronized void stop() {
        if (clock != null) clock.shutdownNow();
        clock = null;
        host = null;
        visible = false;
        generation++;
    }

    // ---- Commands and panel buttons --------------------------------------------------------------------------------

    synchronized void show() {
        if (host == null || host.isHeadless()) return;
        visible = true;
        showOverlay(true);
        if (now() - lastFetch > 60_000L) refresh(true);
    }

    synchronized void hide() {
        if (host == null) return;
        visible = false;
        host.hideOverlay(OVERLAY);
    }

    @Override public void onClose() { hide(); }

    @Override public void onRefresh() { refresh(true); }

    // ---- Home Assistant --------------------------------------------------------------------------------------------

    synchronized void refresh(boolean force) {
        if (host == null) return;
        if (calendar.isEmpty()) {
            render();
            return;
        }
        if (!calendar.startsWith("calendar.")) {
            error = calendar + " ist keine Kalender-Entität. Bitte den Abfallkalender (calendar.*) wählen.";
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
        // From the start of today, so a bin collected this morning still shows as today.
        Map<String, Object> serviceData = new LinkedHashMap<>();
        serviceData.put("start_date_time", Agenda.iso(Agenda.startOfDay(now, 0, zone), zone));
        serviceData.put("end_date_time", Agenda.iso(Agenda.startOfDay(now, lookahead, zone), zone));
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
        remindIfDue();
        if (pending) {
            pending = false;
            refresh(true);
        }
    }

    private static String explain(String failure) {
        String text = failure == null ? "" : failure;
        if (text.startsWith("not_configured")) return "Kiosk Satellite ist nicht mit Home Assistant verbunden.";
        if (text.startsWith("unreachable") || text.startsWith("connection_lost") || text.startsWith("timeout"))
            return "Home Assistant ist gerade nicht erreichbar.";
        if (text.startsWith("too_large")) return "Zu viele Termine für eine Antwort. Bitte einen kürzeren Zeitraum wählen.";
        if (text.startsWith("auth_invalid")) return "Home Assistant hat den Zugang von Kiosk Satellite abgelehnt.";
        return "Abfuhrtermine konnten nicht geladen werden: " + text;
    }

    // ---- Clock and reminder ----------------------------------------------------------------------------------------

    synchronized void tick() {
        if (host == null) return;
        long now = now();
        boolean newDay = !Agenda.dayKey(now, zone()).equals(lastDay);
        if (newDay || now - lastFetch >= refreshMinutes * 60_000L) refresh(true);
        else {
            render();
            publish();
            remindIfDue();
        }
    }

    /** Opens the panel once on the evening before a pickup, from the chosen hour on. */
    private void remindIfDue() {
        if (!remind || host == null || visible || !error.isEmpty() || lastFetch == 0) return;
        long now = now();
        String today = Agenda.dayKey(now, zone());
        if (today.equals(remindedFor)) return;
        Calendar calendarNow = Calendar.getInstance(zone(), Agenda.GERMAN);
        calendarNow.setTimeInMillis(now);
        if (calendarNow.get(Calendar.HOUR_OF_DAY) < remindHour) return;
        if (Pickups.namesOn(Pickups.next(events, bins, now, zone()), 1).isEmpty()) return;
        remindedFor = today;
        show();
    }

    // ---- Output ----------------------------------------------------------------------------------------------------

    private void render() {
        if (panel != null) panel.update(snapshot());
    }

    Snapshot snapshot() {
        String range = "Nächste " + lookahead + (lookahead == 1 ? " Tag" : " Tage");
        if (calendar.isEmpty()) return Snapshot.message(title, range, "Bitte in den Plugin-Einstellungen den Abfallkalender wählen.", false);
        if (bins.isEmpty()) return Snapshot.message(title, range, "Bitte bei mindestens einer Tonne Stichworte eintragen.", false);
        if (!error.isEmpty()) return Snapshot.message(title, range, error, true);
        if (lastFetch == 0 || (loading && events.isEmpty())) return Snapshot.message(title, range, "Abfuhrtermine werden geladen …", false);
        long now = now();
        TimeZone zone = zone();
        lastDay = Agenda.dayKey(now, zone);
        List<Snapshot.Item> items = new ArrayList<>();
        for (Pickups.Next next : Pickups.next(events, bins, now, zone)) {
            if (!next.known() && hideEmpty) continue;
            items.add(new Snapshot.Item(next.bin.name, next.bin.color, Pickups.relative(next.days),
                next.known() ? Agenda.shortDate(next.day, zone) : "", next.known() && next.days <= 1, next.known()));
        }
        String subtitle = range + " · " + Agenda.clock(lastFetch, zone);
        if (items.isEmpty()) return Snapshot.message(title, subtitle, "Keine Abfuhr in den nächsten " + lookahead + " Tagen gefunden. Passen die Stichworte zu den Terminen im Kalender?", false);
        return new Snapshot(title, subtitle, items, tiles, "", false);
    }

    private String statusLine() {
        int known = 0;
        for (Pickups.Next next : Pickups.next(events, bins, now(), zone())) if (next.known()) known++;
        return known + " von " + bins.size() + " Tonnen mit Termin, aktualisiert " + Agenda.clock(now(), zone());
    }

    /** Readings, which ESPHome can also hand to Home Assistant: next pickup, tomorrow, and days per bin. */
    private void publish() {
        if (host == null) return;
        Map<String, Object> next = new LinkedHashMap<>();
        if (!calendar.isEmpty() && lastFetch != 0 && error.isEmpty() && !loading) {
            List<Pickups.Next> pickups = Pickups.next(events, bins, now(), zone());
            String line = "Keine";
            for (Pickups.Next pickup : pickups) {
                if (!pickup.known()) continue;
                line = Pickups.relative(pickup.days) + ": " + Pickups.namesOn(pickups, pickup.days);
                break;
            }
            String tomorrow = Pickups.namesOn(pickups, 1);
            next.put("text_sensor.next_pickup", line);
            next.put("text_sensor.tomorrow", tomorrow.isEmpty() ? "Nichts" : tomorrow);
            next.put("binary_sensor.pickup_tomorrow", !tomorrow.isEmpty());
            for (Pickups.Next pickup : pickups) {
                if (pickup.known()) next.put("sensor.days_" + pickup.bin.key + "|" + pickup.bin.name, (double) pickup.days);
            }
        } else if (loading) {
            return; // Keep the last readings while an answer is on its way.
        }
        // Remove what is gone, publish what changed.
        for (String key : new ArrayList<>(published.keySet())) {
            if (next.containsKey(key)) continue;
            remove(key);
            published.remove(key);
        }
        for (Map.Entry<String, Object> entry : next.entrySet()) {
            if (entry.getValue().equals(published.get(entry.getKey()))) continue;
            put(entry.getKey(), entry.getValue());
            published.put(entry.getKey(), entry.getValue());
        }
    }

    private void put(String id, Object value) {
        if (id.startsWith("text_sensor.")) {
            String key = id.substring("text_sensor.".length());
            host.publishTextSensor(key, key.equals("tomorrow") ? "Morgen abgeholt" : "Nächste Abfuhr", (String) value);
        } else if (id.startsWith("binary_sensor.")) {
            host.publishBinarySensor("pickup_tomorrow", "Abfuhr morgen", "", (Boolean) value);
        } else {
            String[] parts = id.substring("sensor.".length()).split("\\|", 2);
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("unit", "d");
            metadata.put("deviceClass", "duration");
            host.publishSensor(parts[0], parts[1], metadata, (Double) value);
        }
    }

    private void remove(String id) {
        if (id.startsWith("text_sensor.")) host.removeTextSensor(id.substring("text_sensor.".length()));
        else if (id.startsWith("binary_sensor.")) host.removeBinarySensor("pickup_tomorrow");
        else host.removeSensor(id.substring("sensor.".length()).split("\\|", 2)[0]);
    }

    private void showOverlay(boolean animate) {
        if (host == null || host.isHeadless()) return;
        String anchor;
        switch (position) {
            case "Oben": anchor = OverlaySpec.TOP; break;
            case "Rechts": anchor = OverlaySpec.RIGHT; break;
            case "Links": anchor = OverlaySpec.LEFT; break;
            case "Mitte": anchor = OverlaySpec.CENTER; break;
            default: anchor = OverlaySpec.BOTTOM; break;
        }
        String specKey = anchor + width + overPages + scale;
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
