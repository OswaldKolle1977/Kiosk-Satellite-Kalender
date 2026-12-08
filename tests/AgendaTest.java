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
        List<Agenda.Item> items = Agenda.items(events, now, 7, 50, BERLIN, null);
        assert items.size() == 6 : items.size();

        // Today: the holiday that started a week ago, then training running right now. The first item is the next one.
        Agenda.Item urlaub = items.get(0);
        assert urlaub.day.equals("Heute") && urlaub.date.equals("2026-12-08") && urlaub.time.equals("ganztägig");
        assert urlaub.detail.equals("bis Mi 9.12.") : urlaub.detail;
        assert urlaub.next && urlaub.nextLabel.equals("Als Nächstes · heute") : urlaub.nextLabel;
        Agenda.Item training = items.get(1);
        assert training.summary.equals("Training") && training.time.equals("19:00") && training.ongoing && !training.next;
        assert training.nextLabel.isEmpty() && training.detail.isEmpty();

        // Tomorrow: the bin, then the dentist with its place below the title.
        assert items.get(2).day.equals("Morgen") && items.get(2).summary.equals("Müll") && items.get(2).allDay;
        Agenda.Item zahnarzt = items.get(3);
        assert zahnarzt.day.equals("Morgen") && zahnarzt.time.equals("09:00") && zahnarzt.detail.equals("Praxis Dr. Weiß");

        // The day after tomorrow has its own name, later days their weekday and date.
        Agenda.Item nacht = items.get(4);
        assert nacht.day.equals("Übermorgen") && nacht.time.equals("22:00") && nacht.detail.equals("bis Fr 11.12. 06:00") : nacht.detail;
        Agenda.Item markt = items.get(5);
        assert markt.day.equals("Sa 12.12.") && markt.time.equals("ganztägig") && markt.detail.equals("bis So 13.12.") : markt.day;

        assert Agenda.next(events, now, 7, BERLIN).equals("Morgen · Müll") : Agenda.next(events, now, 7, BERLIN);
        assert Agenda.items(events, now, 7, 3, BERLIN, null).size() == 3;
        assert Agenda.items(events, now, 1, 50, BERLIN, null).size() == 2;

        // The next event a few days ahead says how many.
        long monday = Agenda.parseTime("2026-12-07T10:00:00+01:00", BERLIN);
        List<Agenda.Event> later = Agenda.parse(response("calendar.familie", Collections.singletonList(
            event("Arzt: Zahnarzt", "2026-12-09T17:00:00+01:00", "2026-12-09T18:00:00+01:00", null))), "calendar.familie", BERLIN);
        Agenda.Item arzt = Agenda.items(later, monday, 14, 50, BERLIN, null).get(0);
        assert arzt.day.equals("Übermorgen") && arzt.time.equals("17:00") && arzt.nextLabel.equals("Als Nächstes · in 2 Tagen");
        assert Agenda.items(later, Agenda.parseTime("2026-12-09T17:30:00+01:00", BERLIN), 14, 50, BERLIN, null).get(0).nextLabel.equals("Läuft gerade");

        // An event running past midnight shows under today with its end.
        long late = Agenda.parseTime("2026-12-11T01:00:00+01:00", BERLIN);
        Agenda.Item night = Agenda.items(events, late, 7, 50, BERLIN, null).get(0);
        assert night.day.equals("Heute") && night.summary.equals("Nachtschicht");
        assert night.time.equals("bis 06:00") && night.ongoing && night.nextLabel.equals("Läuft gerade") : night.time;

        // Events carry their calendar, and items take that calendar's color.
        assert events.get(0).source.equals("calendar.familie");
        Map<String, String> colors = Collections.singletonMap("calendar.familie", "#E53935");
        assert Agenda.items(events, now, 7, 50, BERLIN, colors).get(0).color.equals("#E53935");
        assert Agenda.items(events, now, 7, 50, BERLIN, null).get(0).color.isEmpty();
        assert Agenda.parseColor("#E53935", 0) == 0xFFE53935 && Agenda.parseColor("rot", 7) == 7;
        assert Agenda.shortDate(Agenda.parseTime("2026-12-24", BERLIN), BERLIN).equals("Do 24.12.");

        // The popup's lines: the full date and time, and how soon.
        assert arzt.when.equals("Mittwoch, 9. Dezember · 17:00 – 18:00 Uhr") : arzt.when;
        assert arzt.relative.equals("in 2 Tagen") && arzt.source.equals("calendar.familie");
        assert arzt.key.equals(later.get(0).key()) && arzt.key.matches("[0-9a-f]{1,16}");
        assert urlaub.when.equals("Dienstag, 1. Dezember – Mittwoch, 9. Dezember") : urlaub.when;
        assert urlaub.relative.equals("heute");
        assert items.get(2).when.equals("Mittwoch, 9. Dezember · ganztägig") && items.get(2).relative.equals("morgen");
        assert nacht.when.equals("Donnerstag, 10. Dezember, 22:00 Uhr – Freitag, 11. Dezember, 06:00 Uhr") : nacht.when;
        assert training.relative.equals("läuft gerade, bis 20:30 Uhr") : training.relative;
        assert zahnarzt.location.equals("Praxis Dr. Weiß") && zahnarzt.relative.equals("morgen");
        long soon = Agenda.parseTime("2026-12-09T16:35:00+01:00", BERLIN);
        assert Agenda.relative(later.get(0), soon, BERLIN).equals("in 25 Minuten");
        assert Agenda.relative(later.get(0), Agenda.parseTime("2026-12-09T13:30:00+01:00", BERLIN), BERLIN).equals("in 3 Stunden");
        assert Agenda.relative(later.get(0), Agenda.parseTime("2026-12-09T16:00:00+01:00", BERLIN), BERLIN).equals("in 1 Stunde");
        List<Map<String, Object>> noted = new ArrayList<>();
        Map<String, Object> withNote = event("Elternabend", "2026-12-10T19:00:00+01:00", "2026-12-10T21:00:00+01:00", "Schule");
        withNote.put("description", "  Unterlagen mitbringen ");
        noted.add(withNote);
        Agenda.Item elternabend = Agenda.items(Agenda.parse(response("calendar.familie", noted), "calendar.familie", BERLIN), now, 7, 50, BERLIN, null).get(0);
        assert elternabend.description.equals("Unterlagen mitbringen") && elternabend.location.equals("Schule");

        // A response that names no calendar, or none at all, gives what it can.
        assert Agenda.parse(Collections.singletonMap("response", Collections.singletonMap("calendar.other", Collections.singletonMap("events", list))), "calendar.familie", BERLIN).size() == 8;
        assert Agenda.parse(null, "calendar.familie", BERLIN).isEmpty();
        List<Map<String, Object>> broken = new ArrayList<>();
        broken.add(event("", "2026-12-09T10:00:00+01:00", null, null));
        broken.add(event("Kaputt", "morgen", "", null));
        List<Agenda.Event> partial = Agenda.parse(response("calendar.familie", broken), "calendar.familie", BERLIN);
        assert partial.size() == 1 && partial.get(0).summary.equals("(Ohne Titel)");
        assert Agenda.items(partial, now, 7, 50, BERLIN, null).get(0).time.equals("10:00");
        System.out.println("AgendaTest passed");
    }
}
