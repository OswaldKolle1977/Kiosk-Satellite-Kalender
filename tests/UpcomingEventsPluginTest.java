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
        final List<String> commands = new ArrayList<>();
        final Map<String, Map<String, Object>> cards = new HashMap<>();
        int overlayShows;
        int cardPublishes;
        String status = "";
        boolean statusError;

        public void subscribe(String event) { subscriptions.add(event); }
        public void unsubscribe(String event) { subscriptions.remove(event); }
        public void haCall(Map<String, Object> message, CommandCallback callback) {
            assert !message.containsKey("id");
            haCalls.add(message);
            haCallbacks.add(callback);
        }
        public void executeCommand(String command, Map<String, Object> arguments, CommandCallback callback) {
            commands.add(command + " " + arguments);
            callback.onResult(true, null, null);
        }
        public void showOverlay(String key, OverlaySpec spec, OverlayFactory factory) {
            assert key.matches("[a-z][a-z0-9_]{0,39}");
            overlays.put(key, spec);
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
    }

    static final class TestPlugin extends UpcomingEventsPlugin {
        long time;
        @Override TimeZone zone() { return BERLIN; }
        @Override long now() { return time; }
    }

    static Map<String, Object> settings(String calendar) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("calendar", calendar);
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

    static Object answer(String entity) {
        List<Object> events = new ArrayList<>();
        events.add(AgendaTest.event("Zahnarzt", "2026-12-09T09:00:00+01:00", "2026-12-09T09:45:00+01:00", null));
        events.add(AgendaTest.event("Müll", "2026-12-10", "2026-12-11", null));
        return Collections.singletonMap("response", Collections.singletonMap(entity, Collections.singletonMap("events", events)));
    }

    public static void main(String[] args) throws Exception {
        Host host = new Host();
        TestPlugin plugin = new TestPlugin();
        plugin.time = Agenda.parseTime("2026-12-08T19:31:00+01:00", BERLIN);

        // No calendar yet: nothing asked, a hint in the panel.
        plugin.start(host, settings(""));
        assert host.haCalls.isEmpty();
        assert plugin.snapshot().message.contains("Kalender wählen");
        assert String.valueOf(host.cards.get("agenda").get("message")).contains("Kalender wählen");

        // Choosing a calendar subscribes to it and asks for the coming week.
        plugin.configure(settings("calendar.familie"));
        assert host.subscriptions.contains("ha.entity.calendar.familie");
        assert host.haCalls.size() == 1;
        Map<String, Object> call = host.haCalls.get(0);
        assert "call_service".equals(call.get("type")) && "calendar".equals(call.get("domain")) && "get_events".equals(call.get("service"));
        assert Boolean.TRUE.equals(call.get("return_response"));
        assert "calendar.familie".equals(((Map<?, ?>) call.get("target")).get("entity_id"));
        Map<?, ?> data = (Map<?, ?>) call.get("service_data");
        assert "2026-12-08T19:31:00+01:00".equals(data.get("start_date_time"));
        assert "2026-12-15T00:00:00+01:00".equals(data.get("end_date_time"));
        assert plugin.snapshot().message.contains("geladen");

        host.haCallbacks.get(0).onResult(true, answer("calendar.familie"), null);
        Snapshot shown = plugin.snapshot();
        assert shown.message.isEmpty() && shown.days.size() == 2;
        assert shown.title.equals("Kommende Termine") && shown.subtitle.equals("Nächste 7 Tage · 19:31") : shown.subtitle;
        assert "Morgen 09:00 · Zahnarzt".equals(host.readings.get("next_event"));
        assert Double.valueOf(2).equals(host.readings.get("event_count"));
        assert host.status.startsWith("2 Termine in 7 Tagen") && !host.statusError : host.status;

        // The native dashboard card reads the same days as data.agenda.
        Map<String, Object> card = host.cards.get("agenda");
        assert "".equals(card.get("message")) && Boolean.FALSE.equals(card.get("error"));
        List<?> cardDays = (List<?>) card.get("days");
        assert cardDays.size() == 2;
        Map<?, ?> firstDay = (Map<?, ?>) cardDays.get(0);
        assert "Morgen".equals(firstDay.get("label")) && "2026-12-09".equals(firstDay.get("date"));
        Map<?, ?> firstRow = (Map<?, ?>) ((List<?>) firstDay.get("rows")).get(0);
        assert "09:00 – 09:45".equals(firstRow.get("time")) && "Zahnarzt".equals(firstRow.get("summary"))
            && "".equals(firstRow.get("location")) && Boolean.FALSE.equals(firstRow.get("ongoing"));
        // Nothing new, nothing published again.
        int published = host.cardPublishes;
        plugin.tick();
        assert host.cardPublishes == published;

        // The entity's name becomes the title, and a change of its next event asks again after the short gap.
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
        plugin.time += UpcomingEventsPlugin.MIN_REFRESH_GAP_MS + 1;
        attributes.put("message", "Müll");
        plugin.onEvent("ks.ha.entity.calendar.familie", state);
        assert host.haCalls.size() == 2;
        // A refresh asked while one is under way runs once it answers.
        plugin.execute("refresh", Collections.emptyMap());
        assert host.haCalls.size() == 2;
        host.haCallbacks.get(1).onResult(false, null, "unreachable: Home Assistant did not answer");
        assert host.statusError && plugin.snapshot().error && plugin.snapshot().message.contains("nicht erreichbar");
        assert !host.readings.containsKey("next_event");
        assert host.haCalls.size() == 3;
        host.haCallbacks.get(2).onResult(true, answer("calendar.familie"), null);
        assert !plugin.snapshot().error;

        // Commands show, hide and toggle the overlay on the chosen side.
        plugin.execute("toggle", Collections.emptyMap());
        assert host.overlays.containsKey(UpcomingEventsPlugin.OVERLAY);
        OverlaySpec spec = host.overlays.get(UpcomingEventsPlugin.OVERLAY);
        assert OverlaySpec.RIGHT.equals(spec.anchor()) && spec.width() == 420 && spec.closeOnOutsideTouch();
        int shows = host.overlayShows;
        // A settings change that keeps the placement updates the content only.
        Map<String, Object> titled = settings("calendar.familie");
        titled.put("title", "Unsere Woche");
        plugin.configure(titled);
        assert host.overlayShows == shows;
        assert plugin.snapshot().title.equals("Unsere Woche");
        titled.put("position", "Links");
        plugin.configure(titled);
        assert host.overlayShows == shows + 1 && OverlaySpec.LEFT.equals(host.overlays.get(UpcomingEventsPlugin.OVERLAY).anchor());
        plugin.onEvent("overlay.closed", Collections.singletonMap("key", UpcomingEventsPlugin.OVERLAY));
        plugin.execute("toggle", Collections.emptyMap());
        assert host.overlays.containsKey(UpcomingEventsPlugin.OVERLAY);
        plugin.execute("hide", Collections.emptyMap());
        assert host.overlays.isEmpty();

        // Tapping a day opens the KS calendar on it.
        plugin.execute("show", Collections.emptyMap());
        plugin.onOpenDay("2026-12-10");
        assert host.overlays.isEmpty();
        assert host.commands.get(0).startsWith("openCalendar") && host.commands.get(0).contains("2026-12-10");

        // After midnight the next tick asks again.
        int calls = host.haCalls.size();
        plugin.time = Agenda.parseTime("2026-12-09T00:01:00+01:00", BERLIN);
        plugin.tick();
        assert host.haCalls.size() == calls + 1;

        // A wrong domain is explained without a call, switching calendars drops the old subscription.
        plugin.configure(settings("sensor.temperatur"));
        assert !host.subscriptions.contains("ha.entity.calendar.familie");
        assert plugin.snapshot().message.contains("keine Kalender-Entität");
        assert host.haCalls.size() == calls + 1;
        // An answer for the old calendar is ignored.
        host.haCallbacks.get(host.haCallbacks.size() - 1).onResult(true, answer("calendar.familie"), null);
        assert plugin.snapshot().message.contains("keine Kalender-Entität");

        plugin.stop();
        plugin.execute("show", Collections.emptyMap());
        System.out.println("UpcomingEventsPluginTest passed");
    }
}
