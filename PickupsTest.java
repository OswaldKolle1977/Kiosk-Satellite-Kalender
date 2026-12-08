// SPDX-License-Identifier: Apache-2.0
package wasteschedule;

import java.util.*;

public final class PickupsTest {
    static final TimeZone BERLIN = TimeZone.getTimeZone("Europe/Berlin");

    static Map<String, Object> event(String summary, String start, String end) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("summary", summary);
        event.put("start", start);
        event.put("end", end);
        return event;
    }

    static List<Map<String, Object>> calendar() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(event("Restmüll", "2026-12-08", "2026-12-09"));
        list.add(event("Gelber Sack", "2026-12-09", "2026-12-10"));
        list.add(event("Altpapier", "2026-12-16", "2026-12-17"));
        list.add(event("Gelber Sack", "2026-12-23", "2026-12-24"));
        list.add(event("Restmüll", "2026-12-22", "2026-12-23"));
        list.add(event("Schadstoffmobil", "2026-12-10", "2026-12-11"));
        list.add(event("Restmüll", "2026-12-01", "2026-12-02"));
        return list;
    }

    static List<Pickups.Bin> bins() {
        List<Pickups.Bin> bins = new ArrayList<>();
        bins.add(new Pickups.Bin("yellow", "Gelbe Tonne", 0xFFF2C200, "Gelbe Tonne, Gelber Sack, Wertstoff"));
        bins.add(new Pickups.Bin("black", "Restmüll", 0xFF424242, "restmüll; hausmüll"));
        bins.add(new Pickups.Bin("blue", "Papier", 0xFF1E63D6, "Papier,Pappe"));
        bins.add(new Pickups.Bin("brown", "Biotonne", 0xFF8B5A2B, "Bio"));
        return bins;
    }

    public static void main(String[] args) {
        long now = Agenda.parseTime("2026-12-08T19:41:00+01:00", BERLIN);
        Object result = Collections.singletonMap("response",
            Collections.singletonMap("calendar.abfall", Collections.singletonMap("events", calendar())));
        List<Agenda.Event> events = Agenda.parse(result, "calendar.abfall", BERLIN);
        List<Pickups.Next> next = Pickups.next(events, bins(), now, BERLIN);

        // Soonest first: today's black bin even in the evening, then yellow tomorrow, paper, and bio without a date.
        assert next.get(0).bin.key.equals("black") && next.get(0).days == 0;
        assert next.get(1).bin.key.equals("yellow") && next.get(1).days == 1;
        assert next.get(2).bin.key.equals("blue") && next.get(2).days == 8;
        assert next.get(3).bin.key.equals("brown") && !next.get(3).known();
        assert Agenda.shortDate(next.get(2).day, BERLIN).equals("Mi. 16.12.");
        assert Pickups.namesOn(next, 1).equals("Gelbe Tonne");
        assert Pickups.namesOn(next, 5).isEmpty();
        assert Pickups.relative(0).equals("Heute") && Pickups.relative(1).equals("Morgen")
            && Pickups.relative(8).equals("in 8 Tagen") && Pickups.relative(-1).equals("Kein Termin");

        // Over the change to summer time a day count stays whole.
        long march = Agenda.parseTime("2027-03-27T10:00:00+01:00", BERLIN);
        List<Agenda.Event> spring = Agenda.parse(Collections.singletonMap("response", Collections.singletonMap("calendar.abfall",
            Collections.singletonMap("events", Collections.singletonList(event("Biomüll", "2027-03-30", "2027-03-31"))))), "calendar.abfall", BERLIN);
        assert Pickups.next(spring, bins(), march, BERLIN).get(0).days == 3;

        // One event can feed two bins, keywords ignore case.
        List<Agenda.Event> both = Agenda.parse(Collections.singletonMap("response", Collections.singletonMap("calendar.abfall",
            Collections.singletonMap("events", Collections.singletonList(event("RESTMÜLL + Papier", "2026-12-11", "2026-12-12"))))), "calendar.abfall", BERLIN);
        List<Pickups.Next> twice = Pickups.next(both, bins(), now, BERLIN);
        assert Pickups.namesOn(twice, 3).equals("Restmüll, Papier") : Pickups.namesOn(twice, 3);

        assert Pickups.parseColor("#1E63D6", 0) == 0xFF1E63D6;
        assert Pickups.parseColor("blau", 7) == 7;
        assert BinIcon.shade(0xFF808080, 0.5f) == 0xFF404040;
        System.out.println("PickupsTest passed");
    }
}
