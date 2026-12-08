// SPDX-License-Identifier: Apache-2.0
package wasteschedule;

import java.util.*;
import me.jxl.kiosk.plugins.OverlayFactory;
import me.jxl.kiosk.plugins.OverlaySpec;
import me.jxl.kiosk.plugins.PluginHost;

public final class WasteSchedulePluginTest {
    static final TimeZone BERLIN = TimeZone.getTimeZone("Europe/Berlin");

    static final class Host implements PluginHost {
        final Set<String> subscriptions = new HashSet<>();
        final List<Map<String, Object>> haCalls = new ArrayList<>();
        final List<CommandCallback> haCallbacks = new ArrayList<>();
        final Map<String, Object> readings = new HashMap<>();
        final Map<String, OverlaySpec> overlays = new HashMap<>();
        String status = "";
        boolean statusError;

        public void subscribe(String event) { subscriptions.add(event); }
        public void unsubscribe(String event) { subscriptions.remove(event); }
        public void haCall(Map<String, Object> message, CommandCallback callback) { haCalls.add(message); haCallbacks.add(callback); }
        public void showOverlay(String key, OverlaySpec spec, OverlayFactory factory) { overlays.put(key, spec); }
        public void hideOverlay(String key) { overlays.remove(key); }
        public void publishTextSensor(String key, String name, String state) { assert state.length() <= 512; readings.put("text_sensor." + key, state); }
        public void removeTextSensor(String key) { readings.remove("text_sensor." + key); }
        public void publishBinarySensor(String key, String name, String deviceClass, Boolean state) { readings.put("binary_sensor." + key, state); }
        public void removeBinarySensor(String key) { readings.remove("binary_sensor." + key); }
        public void publishSensor(String key, String name, Map<String, Object> metadata, Double state) { readings.put("sensor." + key, state); }
        public void removeSensor(String key) { readings.remove("sensor." + key); }
        public void status(String message, boolean error) { status = message; statusError = error; }
        public void showWindow(String title, String message, String buttonLabel) {}
        public void hideWindow() {}
        public void log(String message) {}
    }

    static final class TestPlugin extends WasteSchedulePlugin {
        long time;
        @Override TimeZone zone() { return BERLIN; }
        @Override long now() { return time; }
    }

    static Map<String, Object> settings(String calendar) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("calendar", calendar);
        settings.put("lookahead", 28);
        settings.put("refreshMinutes", 60);
        String[][] bins = {
            {"yellow", "Gelbe Tonne", "Gelbe Tonne, Gelber Sack", "#F2C200"},
            {"black", "Restmüll", "Restmüll", "#424242"},
            {"blue", "Papier", "Papier", "#1E63D6"},
            {"brown", "Biotonne", "Bio", "#8B5A2B"},
        };
        for (String[] bin : bins) {
            settings.put(bin[0] + "Name", bin[1]);
            settings.put(bin[0] + "Keywords", bin[2]);
            settings.put(bin[0] + "Color", bin[3]);
        }
        settings.put("title", "Abfuhrplan");
        settings.put("layout", "Kacheln");
        settings.put("position", "Unten");
        settings.put("width", 600);
        settings.put("textScale", 100);
        settings.put("hideEmpty", true);
        settings.put("overPages", false);
        settings.put("showOnStart", false);
        settings.put("remind", true);
        settings.put("remindHour", 18);
        return settings;
    }

    static Object answer() {
        return Collections.singletonMap("response", Collections.singletonMap("calendar.abfall",
            Collections.singletonMap("events", PickupsTest.calendar())));
    }

    public static void main(String[] args) throws Exception {
        Host host = new Host();
        TestPlugin plugin = new TestPlugin();
        plugin.time = Agenda.parseTime("2026-12-08T17:30:00+01:00", BERLIN);

        plugin.start(host, settings("calendar.abfall"));
        assert host.subscriptions.contains("ha.entity.calendar.abfall");
        Map<?, ?> data = (Map<?, ?>) host.haCalls.get(0).get("service_data");
        assert "2026-12-08T00:00:00+01:00".equals(data.get("start_date_time"));
        assert "2027-01-05T00:00:00+01:00".equals(data.get("end_date_time"));
        host.haCallbacks.get(0).onResult(true, answer(), null);

        Snapshot shown = plugin.snapshot();
        assert shown.tiles && shown.items.size() == 3 : shown.items.size();
        assert shown.items.get(0).name.equals("Restmüll") && shown.items.get(0).relative.equals("Heute") && shown.items.get(0).soon;
        assert shown.items.get(1).relative.equals("Morgen") && shown.items.get(1).date.equals("Mi. 9.12.") && shown.items.get(1).color == 0xFFF2C200;
        assert shown.items.get(2).relative.equals("in 8 Tagen") && !shown.items.get(2).soon;
        assert "Heute: Restmüll".equals(host.readings.get("text_sensor.next_pickup"));
        assert "Gelbe Tonne".equals(host.readings.get("text_sensor.tomorrow"));
        assert Boolean.TRUE.equals(host.readings.get("binary_sensor.pickup_tomorrow"));
        assert Double.valueOf(8).equals(host.readings.get("sensor.days_blue"));
        assert !host.readings.containsKey("sensor.days_brown");
        assert host.status.startsWith("3 von 4 Tonnen") : host.status;

        // Before the reminder hour nothing opens, after it the panel opens once.
        plugin.tick();
        assert host.overlays.isEmpty();
        plugin.time = Agenda.parseTime("2026-12-08T18:01:00+01:00", BERLIN);
        plugin.tick();
        OverlaySpec spec = host.overlays.get(WasteSchedulePlugin.OVERLAY);
        assert spec != null && OverlaySpec.BOTTOM.equals(spec.anchor()) && spec.width() == 600;
        // Opening asks for fresh data.
        assert host.haCalls.size() == 2;
        host.haCallbacks.get(1).onResult(true, answer(), null);
        plugin.onEvent("overlay.closed", Collections.singletonMap("key", WasteSchedulePlugin.OVERLAY));
        host.overlays.clear();
        plugin.time += 120_000L;
        plugin.tick();
        assert host.overlays.isEmpty() : "the reminder shows once a day";

        // Showing bins without a date, as a list.
        Map<String, Object> all = settings("calendar.abfall");
        all.put("hideEmpty", false);
        all.put("layout", "Liste");
        plugin.configure(all);
        shown = plugin.snapshot();
        assert !shown.tiles && shown.items.size() == 4 && shown.items.get(3).relative.equals("Kein Termin") && !shown.items.get(3).known;

        // A bin without keywords disappears, its reading too.
        all.put("blueKeywords", "");
        plugin.configure(all);
        assert plugin.snapshot().items.size() == 3;
        assert !host.readings.containsKey("sensor.days_blue");

        // The next day the counts move on: yellow is today, nothing tomorrow.
        int calls = host.haCalls.size();
        plugin.time = Agenda.parseTime("2026-12-09T07:00:00+01:00", BERLIN);
        plugin.tick();
        assert host.haCalls.size() == calls + 1;
        host.haCallbacks.get(host.haCallbacks.size() - 1).onResult(true, answer(), null);
        assert "Heute: Gelbe Tonne".equals(host.readings.get("text_sensor.next_pickup"));
        assert Boolean.FALSE.equals(host.readings.get("binary_sensor.pickup_tomorrow"));
        assert "Nichts".equals(host.readings.get("text_sensor.tomorrow"));

        // Errors show in the panel and clear the readings.
        plugin.execute("refresh", Collections.emptyMap());
        host.haCallbacks.get(host.haCallbacks.size() - 1).onResult(false, null, "service_not_found: calendar.get_events");
        assert plugin.snapshot().error && host.statusError;
        assert host.readings.isEmpty() : host.readings.toString();

        plugin.configure(settings(""));
        assert host.subscriptions.isEmpty();
        assert plugin.snapshot().message.contains("Abfallkalender wählen");
        plugin.stop();
        plugin.execute("toggle", Collections.emptyMap());
        System.out.println("WasteSchedulePluginTest passed");
    }
}
