// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import java.util.*;
import me.jxl.kiosk.plugins.OverlayFactory;
import me.jxl.kiosk.plugins.OverlaySpec;
import me.jxl.kiosk.plugins.PluginHost;

public final class UpcomingEventsPluginTest {
    static final TimeZone BERLIN = TimeZone.getTimeZone("Europe/Berlin");

    static final class Host implements PluginHost {
        final Set<String> subscriptions = new HashSet<>();
        final List<Map<String, Object>> haCalls = new ArrayList<>();
        final List<CommandCallback> haCallbacks = new ArrayList<>();
        final Map<String, Object> readings = new HashMap<>();
        final Map<String, OverlaySpec> overlays = new HashMap<>();
        final Map<String, OverlayFactory> factories = new HashMap<>();
        final List<String> commands = new ArrayList<>();
        final Map<String, Map<String, Object>> cards = new HashMap<>();
        int overlayShows;
        int cardPublishes;
        int pendingCalls;
        int maxPendingCalls;
        String status = "";
        boolean statusError;

        public void subscribe(String event) { subscriptions.add(event); }
        public void unsubscribe(String event) { subscriptions.remove(event); }
        public void haCall(Map<String, Object> message, CommandCallback callback) {
            assert !message.containsKey("id");
            haCalls.add(message);
            pendingCalls++;
            maxPendingCalls = Math.max(maxPendingCalls, pendingCalls);
            haCallbacks.add((ok, data, error) -> { pendingCalls--; callback.onResult(ok, data, error); });
        }
        public void executeCommand(String command, Map<String, Object> arguments, CommandCallback callback) {
            commands.add(command + " " + arguments);
            callback.onResult(true, null, null);
        }
        public void showOverlay(String key, OverlaySpec spec, OverlayFactory factory) {
            assert key.matches("[a-z][a-z0-9_]{0,39}");
            overlays.put(key, spec);
            factories.put(key, factory);
            overlayShows++;
        }
        public void hideOverlay(String key) { overlays.remove(key); }
        public void publishCardData(String key, Map<String, Object> data) {
            assert key.matches("[a-z][a-zA-Z0-9_]*");
            cards.put(key, data);
            cardPublishes++;
        }
        public void publishTextSensor(String key, String name, String state) { assert state.length() <= 512; readings.put(key, state); }
        public void removeTextSensor(String key) { readings.remove(key); }
        public void publishSensor(String key, String name, Map<String, Object> metadata, Double state) { readings.put(key, state); }
        public void removeSensor(String key) { readings.remove(key); }
        public void status(String message, boolean error) { status = message; statusError = error; }
        public void showWindow(String title, String message, String buttonLabel) {}
        public void hideWindow() {}
        public void log(String message) {}

        /** The entity the last request asked for. */
        String lastEntity() { return String.valueOf(((Map<?, ?>) haCalls.get(haCalls.size() - 1).get("target")).get("entity_id")); }
        void answerLast(Object data) { haCallbacks.get(haCallbacks.size() - 1).onResult(true, data, null); }
        void failLast(String error) { haCallbacks.get(haCallbacks.size() - 1).onResult(false, null, error); }
    }

    static final class TestPlugin extends UpcomingEventsPlugin {
        long time;
        @Override TimeZone zone() { return BERLIN; }
        @Override long now() { return time; }
    }

    static Map<String, Object> row(String entity, String color) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("entity", entity);
        row.put("color", color);
        return row;
    }

    static Map<String, Object> settings(Map<String, Object>... calendars) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("calendars", Arrays.asList(calendars));
        settings.put("showColors", true);
        settings.put("days", 7);
        settings.put("maxEvents", 25);
        settings.put("refreshMinutes", 15);
        settings.put("title", "");
        settings.put("position", "Rechts");
        settings.put("width", 420);
        settings.put("textScale", 100);
        settings.put("overPages", false);
        settings.put("showOnStart", false);
        return settings;
    }

    static Object answer(String entity, Map<String, Object>... events) {
        return Collections.singletonMap("response", Collections.singletonMap(entity, Collections.singletonMap("events", Arrays.asList(events))));
    }

    static Object familie() {
        return answer("calendar.familie",
            AgendaTest.event("Zahnarzt", "2026-12-09T09:00:00+01:00", "2026-12-09T09:45:00+01:00", null),
            AgendaTest.event("Müll", "2026-12-10", "2026-12-11", null));
    }

    static Object arbeit() {
        return answer("calendar.arbeit",
            AgendaTest.event("Team-Meeting", "2026-12-09T08:30:00+01:00", "2026-12-09T09:30:00+01:00", "Büro"),
            AgendaTest.event("Kundentermin", "2026-12-10T14:00:00+01:00", "2026-12-10T15:00:00+01:00", null));
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        Host host = new Host();
        TestPlugin plugin = new TestPlugin();
        plugin.time = Agenda.parseTime("2026-12-08T19:31:00+01:00", BERLIN);

        // No calendar yet: nothing asked, a hint in the panel and on the card.
        plugin.start(host, settings());
        assert host.haCalls.isEmpty();
        assert plugin.snapshot().message.contains("mindestens einen Kalender");
        assert String.valueOf(host.cards.get("agenda").get("message")).contains("mindestens einen Kalender");

        // One calendar: subscribed and asked for the coming week.
        plugin.configure(settings(row("calendar.familie", "#E53935")));
        assert host.subscriptions.contains("ha.entity.calendar.familie");
        assert host.haCalls.size() == 1 && "calendar.familie".equals(host.lastEntity());
        Map<String, Object> call = host.haCalls.get(0);
        assert "call_service".equals(call.get("type")) && "calendar".equals(call.get("domain")) && "get_events".equals(call.get("service"));
        assert Boolean.TRUE.equals(call.get("return_response"));
        Map<?, ?> data = (Map<?, ?>) call.get("service_data");
        assert "2026-12-08T19:31:00+01:00".equals(data.get("start_date_time"));
        assert "2026-12-15T00:00:00+01:00".equals(data.get("end_date_time"));
        assert plugin.snapshot().message.contains("geladen");
        host.answerLast(familie());
        Snapshot shown = plugin.snapshot();
        assert shown.message.isEmpty() && shown.items.size() == 2;
        assert shown.title.equals("Kommende Termine") && shown.summary.equals("2 Termine in 7 Tagen") : shown.summary;
        assert "Morgen 09:00 · Zahnarzt".equals(host.readings.get("next_event"));
        assert Double.valueOf(2).equals(host.readings.get("event_count"));
        assert host.status.startsWith("2 Termine aus 1 Kalender in 7 Tagen") && !host.statusError : host.status;

        // The card reads the same items as data.agenda, each in its calendar's color, the first marked as next.
        Map<String, Object> card = host.cards.get("agenda");
        assert "2 Termine in 7 Tagen".equals(card.get("summary"));
        Map<?, ?> firstRow = (Map<?, ?>) ((List<?>) card.get("items")).get(0);
        assert "Morgen".equals(firstRow.get("day")) && "2026-12-09".equals(firstRow.get("date")) && "09:00".equals(firstRow.get("time"));
        assert "Zahnarzt".equals(firstRow.get("summary")) && "".equals(firstRow.get("detail")) && "#E53935".equals(firstRow.get("color"));
        assert Boolean.TRUE.equals(firstRow.get("next")) && "Als Nächstes · morgen".equals(firstRow.get("next_label"));
        Map<?, ?> secondRow = (Map<?, ?>) ((List<?>) card.get("items")).get(1);
        assert Boolean.FALSE.equals(secondRow.get("next")) && "ganztägig".equals(secondRow.get("time")) && Boolean.TRUE.equals(secondRow.get("all_day"));
        int published = host.cardPublishes;
        plugin.tick();
        assert host.cardPublishes == published : "nothing new, nothing published";

        // With one calendar its name becomes the title.
        Map<String, Object> state = new HashMap<>();
        state.put("status", "available");
        state.put("state", "off");
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("friendly_name", "Familie");
        attributes.put("message", "Zahnarzt");
        state.put("attributes", attributes);
        plugin.onEvent("ks.ha.entity.calendar.familie", state);
        assert plugin.snapshot().title.equals("Familie");
        assert host.haCalls.size() == 1 : "too soon after the last answer";

        // A second calendar is subscribed and both are asked again, one after the other.
        int calls = host.haCalls.size();
        Map<String, Object> two = settings(row("calendar.familie", "#E53935"), row("calendar.arbeit", "#43A047"));
        plugin.configure(two);
        assert host.subscriptions.contains("ha.entity.calendar.arbeit");
        assert host.haCalls.size() == calls + 1 && "calendar.familie".equals(host.lastEntity());
        host.answerLast(familie());
        assert host.haCalls.size() == calls + 2 && "calendar.arbeit".equals(host.lastEntity());
        assert host.maxPendingCalls == 1 : "one request at a time";
        host.answerLast(arbeit());

        // One list, sorted by time, the title general again.
        shown = plugin.snapshot();
        assert shown.title.equals("Kommende Termine");
        assert shown.items.size() == 4 && shown.summary.equals("4 Termine in 7 Tagen");
        assert shown.items.get(0).summary.equals("Team-Meeting") && shown.items.get(0).color.equals("#43A047") && shown.items.get(0).next;
        assert shown.items.get(0).detail.equals("Büro");
        assert shown.items.get(1).summary.equals("Zahnarzt") && shown.items.get(1).color.equals("#E53935") && !shown.items.get(1).next;
        assert shown.items.get(2).summary.equals("Müll") && shown.items.get(2).day.equals("Übermorgen");
        assert shown.items.get(3).summary.equals("Kundentermin") && shown.items.get(3).time.equals("14:00");
        assert "Morgen 08:30 · Team-Meeting".equals(host.readings.get("next_event"));
        assert Double.valueOf(4).equals(host.readings.get("event_count"));
        assert host.status.startsWith("4 Termine aus 2 Kalendern") : host.status;

        // A color change redraws without asking Home Assistant.
        calls = host.haCalls.size();
        plugin.configure(settings(row("calendar.familie", "#FDD835"), row("calendar.arbeit", "#43A047")));
        assert host.haCalls.size() == calls;
        assert plugin.snapshot().items.get(1).color.equals("#FDD835");

        // One calendar failing keeps the other's events and says so.
        plugin.time += UpcomingEventsPlugin.MIN_REFRESH_GAP_MS + 1;
        plugin.execute("refresh", Collections.emptyMap());
        host.answerLast(familie());
        host.failLast("unreachable: Home Assistant did not answer");
        shown = plugin.snapshot();
        assert !shown.error && shown.summary.equals("2 Termine in 7 Tagen · 1 Kalender fehlt") : shown.summary;
        assert shown.items.size() == 2 && shown.items.get(0).summary.equals("Zahnarzt");
        assert host.status.contains("calendar.arbeit: Home Assistant ist gerade nicht erreichbar.") && !host.statusError;

        // Both failing is an error.
        plugin.execute("refresh", Collections.emptyMap());
        host.failLast("unreachable: x");
        host.failLast("unreachable: x");
        assert plugin.snapshot().error && plugin.snapshot().message.startsWith("Keiner der Kalender");
        assert host.statusError && !host.readings.containsKey("next_event");
        plugin.execute("refresh", Collections.emptyMap());
        host.answerLast(familie());
        host.answerLast(arbeit());
        assert !plugin.snapshot().error && !plugin.snapshot().summary.contains("fehlt");

        // A refresh asked while a round is under way runs once it ends.
        calls = host.haCalls.size();
        plugin.time += UpcomingEventsPlugin.MIN_REFRESH_GAP_MS + 1;
        plugin.execute("refresh", Collections.emptyMap());
        plugin.execute("refresh", Collections.emptyMap());
        assert host.haCalls.size() == calls + 1;
        host.answerLast(familie());
        host.answerLast(arbeit());
        assert host.haCalls.size() == calls + 3 : "the second refresh starts its own round";
        host.answerLast(familie());
        host.answerLast(arbeit());

        // Removing a calendar drops its subscription and events without asking again.
        calls = host.haCalls.size();
        plugin.configure(settings(row("calendar.arbeit", "#43A047")));
        assert !host.subscriptions.contains("ha.entity.calendar.familie") && host.subscriptions.contains("ha.entity.calendar.arbeit");
        assert host.haCalls.size() == calls;
        for (Agenda.Item item : plugin.snapshot().items) assert !item.summary.equals("Zahnarzt");
        plugin.configure(two);
        host.answerLast(familie());
        host.answerLast(arbeit());

        // Entities that are no calendar are explained, the rest still shows.
        plugin.configure(settings(row("calendar.familie", "#E53935"), row("sensor.temperatur", "#000000")));
        assert "calendar.familie".equals(host.lastEntity());
        host.answerLast(familie());
        assert plugin.snapshot().summary.endsWith("1 Kalender fehlt");
        assert host.status.contains("sensor.temperatur ist keine Kalender-Entität");

        // Duplicates count once, more than 16 are cut.
        List<Map<String, Object>> many = new ArrayList<>();
        many.add(row("calendar.familie", "#E53935"));
        many.add(row("calendar.familie", "#43A047"));
        for (int i = 0; i < 20; i++) many.add(row("calendar.c" + i, "#43A047"));
        plugin.configure(settings(many.toArray(new Map[0])));
        long subscribed = host.subscriptions.stream().filter(s -> s.startsWith("ha.entity.calendar.")).count();
        assert subscribed == UpcomingEventsPlugin.MAX_CALENDARS : subscribed;
        while (host.pendingCalls > 0) host.answerLast(answer(host.lastEntity()));
        plugin.configure(two);
        while (host.pendingCalls > 0) host.answerLast(host.lastEntity().equals("calendar.arbeit") ? arbeit() : familie());

        // Commands show, hide and toggle the overlay on the chosen side.
        plugin.execute("toggle", Collections.emptyMap());
        OverlaySpec spec = host.overlays.get(UpcomingEventsPlugin.OVERLAY);
        assert spec != null && OverlaySpec.RIGHT.equals(spec.anchor()) && spec.width() == 420 && spec.closeOnOutsideTouch();
        while (host.pendingCalls > 0) host.answerLast(host.lastEntity().equals("calendar.arbeit") ? arbeit() : familie());
        int shows = host.overlayShows;
        Map<String, Object> titled = new LinkedHashMap<>(two);
        titled.put("title", "Unsere Woche");
        plugin.configure(titled);
        assert host.overlayShows == shows && plugin.snapshot().title.equals("Unsere Woche");
        titled.put("position", "Links");
        plugin.configure(titled);
        assert host.overlayShows == shows + 1 && OverlaySpec.LEFT.equals(host.overlays.get(UpcomingEventsPlugin.OVERLAY).anchor());
        plugin.onEvent("overlay.closed", Collections.singletonMap("key", UpcomingEventsPlugin.OVERLAY));
        plugin.execute("hide", Collections.emptyMap());
        assert host.overlays.isEmpty();

        // Tapping an event in the panel opens its details in a popup over the panel.
        plugin.execute("show", Collections.emptyMap());
        String meetingKey = plugin.snapshot().items.get(0).key;
        String muellKey = plugin.snapshot().items.get(2).key;
        plugin.onEvent("ks.ha.entity.calendar.familie", state);
        plugin.onSelect(muellKey);
        OverlaySpec popup = host.overlays.get(UpcomingEventsPlugin.DETAILS);
        assert popup != null && OverlaySpec.CENTER.equals(popup.anchor()) && host.overlays.containsKey(UpcomingEventsPlugin.OVERLAY);
        DetailPanel.Detail detail = ((DetailPanel) host.factories.get(UpcomingEventsPlugin.DETAILS)).detail();
        assert detail.summary.equals("Müll") && detail.calendar.equals("Familie") : detail.calendar;
        assert detail.when.equals("Donnerstag, 10. Dezember · ganztägig") && detail.relative.equals("in 2 Tagen") : detail.relative;
        assert detail.date.equals("2026-12-10");
        plugin.onCloseDetails();
        assert !host.overlays.containsKey(UpcomingEventsPlugin.DETAILS);

        // The card's link passes the key, a calendar without a name shows its entity.
        plugin.execute("details", Collections.singletonMap("args", Collections.singletonList(meetingKey)));
        detail = ((DetailPanel) host.factories.get(UpcomingEventsPlugin.DETAILS)).detail();
        assert detail.summary.equals("Team-Meeting") && detail.calendar.equals("calendar.arbeit") && detail.location.equals("Büro");
        assert detail.when.equals("Mittwoch, 9. Dezember · 08:30 – 09:30 Uhr") && detail.relative.equals("morgen");
        // Without a key, or with a stale or odd one, the next event.
        plugin.execute("details", Collections.emptyMap());
        assert ((DetailPanel) host.factories.get(UpcomingEventsPlugin.DETAILS)).detail().summary.equals("Team-Meeting");
        plugin.execute("details", Collections.singletonMap("args", Collections.singletonList("<script>")));
        assert ((DetailPanel) host.factories.get(UpcomingEventsPlugin.DETAILS)).detail().summary.equals("Team-Meeting");
        Map<?, ?> cardRow = (Map<?, ?>) ((List<?>) host.cards.get("agenda").get("items")).get(2);
        assert muellKey.equals(cardRow.get("key"));

        // "Im Kalender öffnen" closes both and opens the KS calendar on that day.
        plugin.onOpenDay("2026-12-10");
        assert host.overlays.isEmpty();
        assert host.commands.get(0).startsWith("openCalendar") && host.commands.get(0).contains("2026-12-10");

        // Up to 50 days: asked for that window and named in the summary.
        Map<String, Object> long50 = new LinkedHashMap<>(two);
        long50.put("days", 50);
        plugin.configure(long50);
        assert "2027-01-27T00:00:00+01:00".equals(((Map<?, ?>) host.haCalls.get(host.haCalls.size() - 1).get("service_data")).get("end_date_time"));
        while (host.pendingCalls > 0) host.answerLast(host.lastEntity().equals("calendar.arbeit") ? arbeit() : familie());
        assert plugin.snapshot().summary.equals("4 Termine in 50 Tagen") : plugin.snapshot().summary;
        long50.put("days", 99);
        plugin.configure(long50);
        while (host.pendingCalls > 0) host.answerLast(host.lastEntity().equals("calendar.arbeit") ? arbeit() : familie());
        assert plugin.snapshot().summary.endsWith("in 50 Tagen");

        // After midnight the next tick starts a new round.
        while (host.pendingCalls > 0) host.answerLast(host.lastEntity().equals("calendar.arbeit") ? arbeit() : familie());
        calls = host.haCalls.size();
        plugin.time = Agenda.parseTime("2026-12-09T00:01:00+01:00", BERLIN);
        plugin.tick();
        assert host.haCalls.size() == calls + 1;

        plugin.stop();
        plugin.execute("show", Collections.emptyMap());
        System.out.println("UpcomingEventsPluginTest passed");
    }
}
