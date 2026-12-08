// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import java.util.*;

public final class AgendaTest {
    static final TimeZone BERLIN = TimeZone.getTimeZone("Europe/Berlin");

    static Map<String, Object> event(String summary, String start, String end, String location) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("summary", summary);
        event.put("start", start);
        event.put("end", end);
        if (location != null) event.put("location", location);
        return event;
    }

    static Object response(String entity, List<Map<String, Object>> events) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("context", Collections.singletonMap("id", "x"));
        result.put("response", Collections.singletonMap(entity, Collections.singletonMap("events", events)));
        return result;
    }

    public static void main(String[] args) {
        // Tuesday 8 December 2026, 19:31 in Berlin.
        long now = Agenda.parseTime("2026-12-08T19:31:00+01:00", BERLIN);
        assert Agenda.iso(now, BERLIN).equals("2026-12-08T19:31:00+01:00") : Agenda.iso(now, BERLIN);
        assert Agenda.iso(Agenda.startOfDay(now, 7, BERLIN), BERLIN).equals("2026-12-15T00:00:00+01:00");
        // Summer time keeps its own offset.
        long summer = Agenda.parseTime("2026-07-01T10:00:00Z", BERLIN);
        assert Agenda.iso(summer, BERLIN).equals("2026-07-01T12:00:00+02:00");
        // Without an offset a time is local.
        assert Agenda.parseTime("2026-12-08 19:31:00", BERLIN) == now;
        assert Agenda.parseTime("2026-12-08T18:31:00.000000+00:00", BERLIN) == now;
        assert Agenda.parseTime("nonsense", BERLIN) == null;

        List<Map<String, Object>> list = new ArrayList<>();
        list.add(event("Zahnarzt", "2026-12-09T09:00:00+01:00", "2026-12-09T09:45:00+01:00", "Praxis Dr. Weiß"));
        list.add(event("Weihnachtsmarkt", "2026-12-12", "2026-12-14", null));
        list.add(event("Müll", "2026-12-09", "2026-12-10", null));
        list.add(event("Schon vorbei", "2026-12-08T08:00:00+01:00", "2026-12-08T09:00:00+01:00", null));
        list.add(event("Training", "2026-12-08T19:00:00+01:00", "2026-12-08T20:30:00+01:00", ""));
        list.add(event("Zu spät", "2026-12-15T10:00:00+01:00", "2026-12-15T11:00:00+01:00", null));
        list.add(event("Nachtschicht", "2026-12-10T22:00:00+01:00", "2026-12-11T06:00:00+01:00", null));
        list.add(event("Urlaub", "2026-12-01", "2026-12-10", null));

        List<Agenda.Event> events = Agenda.parse(response("calendar.familie", list), "calendar.familie", BERLIN);
        assert events.size() == 8;
        List<Agenda.Day> days = Agenda.days(events, now, 7, 50, BERLIN);
        assert days.size() == 4 : days.size();

        Agenda.Day today = days.get(0);
        assert today.label.equals("Heute") && today.date.equals("2026-12-08");
        assert today.rows.size() == 2 : today.rows.size();
        assert today.rows.get(0).summary.equals("Urlaub") && today.rows.get(0).time.equals("bis Mi. 9.12.") : today.rows.get(0).time;
        assert today.rows.get(1).summary.equals("Training") && today.rows.get(1).time.equals("19:00 – 20:30") && today.rows.get(1).ongoing;

        Agenda.Day tomorrow = days.get(1);
        assert tomorrow.label.equals("Morgen");
        assert tomorrow.rows.get(0).summary.equals("Müll") && tomorrow.rows.get(0).time.equals("Ganztägig");
        assert tomorrow.rows.get(1).summary.equals("Zahnarzt") && tomorrow.rows.get(1).time.equals("09:00 – 09:45");
        assert tomorrow.rows.get(1).location.equals("Praxis Dr. Weiß");

        Agenda.Day thursday = days.get(2);
        assert thursday.label.equals("Donnerstag, 10. Dezember") : thursday.label;
        assert thursday.rows.get(0).time.equals("22:00 – Fr. 11.12. 06:00") : thursday.rows.get(0).time;

        Agenda.Day saturday = days.get(3);
        assert saturday.label.equals("Samstag, 12. Dezember");
        assert saturday.rows.get(0).time.equals("bis So. 13.12.") : saturday.rows.get(0).time;

        assert Agenda.count(days) == 6;
        assert Agenda.next(events, now, 7, BERLIN).equals("Morgen · Müll") : Agenda.next(events, now, 7, BERLIN);
        assert Agenda.count(Agenda.days(events, now, 7, 3, BERLIN)) == 3;
        assert Agenda.count(Agenda.days(events, now, 1, 50, BERLIN)) == 2;

        // An event running past midnight shows under today with its end.
        long late = Agenda.parseTime("2026-12-11T01:00:00+01:00", BERLIN);
        Agenda.Day night = Agenda.days(events, late, 7, 50, BERLIN).get(0);
        assert night.label.equals("Heute") && night.rows.get(0).summary.equals("Nachtschicht");
        assert night.rows.get(0).time.equals("bis 06:00") && night.rows.get(0).ongoing : night.rows.get(0).time;

        // Events carry their calendar, and rows take that calendar's color.
        assert events.get(0).source.equals("calendar.familie");
        Map<String, String> colors = Collections.singletonMap("calendar.familie", "#E53935");
        assert Agenda.days(events, now, 7, 50, BERLIN, colors).get(0).rows.get(0).color.equals("#E53935");
        assert Agenda.days(events, now, 7, 50, BERLIN).get(0).rows.get(0).color.isEmpty();
        assert Agenda.parseColor("#E53935", 0) == 0xFFE53935 && Agenda.parseColor("rot", 7) == 7;

        // A response that names no calendar, or none at all, gives what it can.
        assert Agenda.parse(Collections.singletonMap("response", Collections.singletonMap("calendar.other", Collections.singletonMap("events", list))), "calendar.familie", BERLIN).size() == 8;
        assert Agenda.parse(null, "calendar.familie", BERLIN).isEmpty();
        List<Map<String, Object>> broken = new ArrayList<>();
        broken.add(event("", "2026-12-09T10:00:00+01:00", null, null));
        broken.add(event("Kaputt", "morgen", "", null));
        List<Agenda.Event> partial = Agenda.parse(response("calendar.familie", broken), "calendar.familie", BERLIN);
        assert partial.size() == 1 && partial.get(0).summary.equals("(Ohne Titel)");
        assert Agenda.days(partial, now, 7, 50, BERLIN).get(0).rows.get(0).time.equals("10:00");
        System.out.println("AgendaTest passed");
    }
}
