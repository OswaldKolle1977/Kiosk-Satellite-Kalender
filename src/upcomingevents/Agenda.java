// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the responses of Home Assistant's calendar.get_events into days and rows ready to draw. Plain Java without
 * java.time, so it runs on Android 7 and in the JVM tests.
 */
final class Agenda {
    static final Locale GERMAN = Locale.GERMANY;

    /** One calendar event. Times are epoch milliseconds, an all-day end is exclusive like in Home Assistant. */
    static final class Event implements Comparable<Event> {
        final String summary;
        final String location;
        final long start;
        final long end;
        final boolean allDay;
        /** The calendar entity the event comes from. */
        final String source;

        Event(String summary, String location, long start, long end, boolean allDay) {
            this(summary, location, start, end, allDay, "");
        }

        Event(String summary, String location, long start, long end, boolean allDay, String source) {
            this.summary = summary;
            this.location = location;
            this.start = start;
            this.end = Math.max(start, end);
            this.allDay = allDay;
            this.source = source == null ? "" : source;
        }

        @Override public int compareTo(Event other) {
            // All-day events first on a day, then by start time, then by title.
            if (start != other.start) return start < other.start ? -1 : 1;
            if (allDay != other.allDay) return allDay ? -1 : 1;
            int bySummary = summary.compareToIgnoreCase(other.summary);
            return bySummary != 0 ? bySummary : source.compareTo(other.source);
        }
    }

    /** One drawn row. */
    static final class Row {
        final String time;
        final String summary;
        final String location;
        final boolean ongoing;
        /** The color of the event's calendar as #RRGGBB, or empty. */
        final String color;

        Row(String time, String summary, String location, boolean ongoing) {
            this(time, summary, location, ongoing, "");
        }

        Row(String time, String summary, String location, boolean ongoing, String color) {
            this.time = time;
            this.summary = summary;
            this.location = location;
            this.ongoing = ongoing;
            this.color = color == null ? "" : color;
        }
    }

    /** One day with its rows. */
    static final class Day {
        final String label;
        final String date;
        final List<Row> rows = new ArrayList<>();

        Day(String label, String date) {
            this.label = label;
            this.date = date;
        }
    }

    private static final Pattern DATE = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    private static final Pattern DATE_TIME = Pattern.compile(
        "(\\d{4})-(\\d{2})-(\\d{2})[T ](\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.\\d+)?)?\\s*(Z|[+-]\\d{2}:?\\d{2})?");

    private Agenda() {}

    // ---- Request -------------------------------------------------------------------------------------------------

    /** Midnight at the start of the local day that holds {@code time}, plus {@code days} days. */
    static long startOfDay(long time, int days, TimeZone zone) {
        Calendar calendar = Calendar.getInstance(zone, GERMAN);
        calendar.setTimeInMillis(time);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        calendar.add(Calendar.DAY_OF_MONTH, days);
        return calendar.getTimeInMillis();
    }

    /** ISO 8601 with the zone's offset, the form calendar.get_events accepts, such as 2026-12-08T19:31:00+01:00. */
    static String iso(long time, TimeZone zone) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
        format.setTimeZone(zone);
        int offset = zone.getOffset(time) / 60000;
        char sign = offset < 0 ? '-' : '+';
        offset = Math.abs(offset);
        return format.format(new Date(time)) + String.format(Locale.ROOT, "%c%02d:%02d", sign, offset / 60, offset % 60);
    }

    static String dayKey(long time, TimeZone zone) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        format.setTimeZone(zone);
        return format.format(new Date(time));
    }

    // ---- Parsing -------------------------------------------------------------------------------------------------

    /**
     * Reads the events of {@code entity} from a call_service result: {@code {response: {calendar.x: {events: [...]}}}}.
     * Events that cannot be read are skipped. Returns them sorted.
     */
    static List<Event> parse(Object result, String entity, TimeZone zone) {
        Map<?, ?> response = map(map(result).get("response"));
        Object events = map(response.get(entity)).get("events");
        if (!(events instanceof List)) {
            // Some versions answer for the only calendar asked without naming it twice.
            if (response.size() == 1) events = map(response.values().iterator().next()).get("events");
        }
        List<Event> parsed = new ArrayList<>();
        if (!(events instanceof List)) return parsed;
        for (Object item : (List<?>) events) {
            Map<?, ?> event = map(item);
            String startText = text(event.get("start"));
            String endText = text(event.get("end"));
            boolean allDay = DATE.matcher(startText).matches();
            Long start = parseTime(startText, zone);
            if (start == null) continue;
            Long end = parseTime(endText, zone);
            if (end == null) end = allDay ? startOfDay(start, 1, zone) : start;
            String summary = text(event.get("summary")).trim();
            if (summary.isEmpty()) summary = "(Ohne Titel)";
            parsed.add(new Event(summary, text(event.get("location")).trim(), start, end, allDay, entity));
        }
        Collections.sort(parsed);
        return parsed;
    }

    /** A date (local midnight) or a date and time with or without an offset (local when none). Null if unreadable. */
    static Long parseTime(String text, TimeZone zone) {
        if (text == null) return null;
        text = text.trim();
        Matcher date = DATE.matcher(text);
        if (date.matches()) {
            Calendar calendar = Calendar.getInstance(zone, GERMAN);
            calendar.clear();
            calendar.set(num(date.group(1)), num(date.group(2)) - 1, num(date.group(3)), 0, 0, 0);
            return calendar.getTimeInMillis();
        }
        Matcher time = DATE_TIME.matcher(text);
        if (!time.matches()) return null;
        String offset = time.group(7);
        TimeZone parsedZone = zone;
        if (offset != null) {
            if (offset.equals("Z")) parsedZone = TimeZone.getTimeZone("UTC");
            else {
                String digits = offset.replace(":", "");
                parsedZone = TimeZone.getTimeZone("GMT" + digits.substring(0, 3) + ":" + digits.substring(3));
            }
        }
        Calendar calendar = Calendar.getInstance(parsedZone, GERMAN);
        calendar.clear();
        calendar.set(num(time.group(1)), num(time.group(2)) - 1, num(time.group(3)),
            num(time.group(4)), num(time.group(5)), time.group(6) == null ? 0 : num(time.group(6)));
        return calendar.getTimeInMillis();
    }

    // ---- Layout --------------------------------------------------------------------------------------------------

    /**
     * Groups the events from {@code now} to the end of {@code days} local days. An event that started earlier and is
     * still running shows under today. Past events and those beyond the window are left out. At most {@code limit}
     * rows are kept.
     */
    static List<Day> days(List<Event> events, long now, int days, int limit, TimeZone zone) {
        return days(events, now, days, limit, zone, null);
    }

    /** As {@link #days}, with each row in the color its calendar has in {@code colors}. */
    static List<Day> days(List<Event> events, long now, int days, int limit, TimeZone zone, Map<String, String> colors) {
        long today = startOfDay(now, 0, zone);
        long windowEnd = startOfDay(now, days, zone);
        List<Day> result = new ArrayList<>();
        Day current = null;
        int count = 0;
        for (Event event : events) {
            if (count >= limit) break;
            if (event.end <= now) continue;
            if (event.start >= windowEnd) continue;
            long shown = Math.max(event.start, today);
            String key = dayKey(shown, zone);
            if (current == null || !current.date.equals(key)) {
                current = findOrAdd(result, key, dayLabel(shown, now, zone));
            }
            boolean ongoing = !event.allDay && event.start <= now && event.end > now;
            String color = colors == null ? null : colors.get(event.source);
            current.rows.add(new Row(timeText(event, shown, zone), event.summary, event.location, ongoing, color));
            count++;
        }
        return result;
    }

    /** Counts the rows that {@link #days} would draw. */
    static int count(List<Day> days) {
        int count = 0;
        for (Day day : days) count += day.rows.size();
        return count;
    }

    /** A short line for the next event, such as "Morgen 09:00 · Zahnarzt". Empty when there is none. */
    static String next(List<Event> events, long now, int days, TimeZone zone) {
        long windowEnd = startOfDay(now, days, zone);
        for (Event event : events) {
            if (event.start < now || event.start >= windowEnd) continue;
            String when = dayLabel(event.start, now, zone);
            if (!event.allDay) when += " " + clock(event.start, zone);
            String line = when + " · " + event.summary;
            return line.length() > 512 ? line.substring(0, 512) : line;
        }
        return "";
    }

    private static Day findOrAdd(List<Day> days, String key, String label) {
        for (Day day : days) if (day.date.equals(key)) return day;
        Day day = new Day(label, key);
        // Days stay in date order, since events arrive sorted by start and ongoing ones clamp to today.
        int index = 0;
        while (index < days.size() && days.get(index).date.compareTo(key) < 0) index++;
        days.add(index, day);
        return day;
    }

    static String dayLabel(long time, long now, TimeZone zone) {
        long today = startOfDay(now, 0, zone);
        long day = startOfDay(time, 0, zone);
        if (day == today) return "Heute";
        if (day == startOfDay(now, 1, zone)) return "Morgen";
        SimpleDateFormat format = new SimpleDateFormat("EEEE, d. MMMM", GERMAN);
        format.setTimeZone(zone);
        return format.format(new Date(time));
    }

    static String timeText(Event event, long shownDay, TimeZone zone) {
        if (event.allDay) {
            long lastDay = startOfDay(event.end - 1, 0, zone);
            if (lastDay <= startOfDay(shownDay, 0, zone)) return "Ganztägig";
            return "bis " + shortDate(lastDay, zone);
        }
        boolean startsToday = startOfDay(event.start, 0, zone) == startOfDay(shownDay, 0, zone);
        boolean endsSameDay = startOfDay(event.end, 0, zone) == startOfDay(shownDay, 0, zone)
            || event.end == startOfDay(shownDay, 1, zone);
        String start = startsToday ? clock(event.start, zone) : "seit " + shortDate(event.start, zone);
        if (event.end == event.start) return start;
        if (endsSameDay) return startsToday ? start + " – " + clock(event.end, zone) : "bis " + clock(event.end, zone);
        return start + " – " + shortDate(event.end, zone) + " " + clock(event.end, zone);
    }

    static String clock(long time, TimeZone zone) {
        SimpleDateFormat format = new SimpleDateFormat("HH:mm", GERMAN);
        format.setTimeZone(zone);
        return format.format(new Date(time));
    }

    static String shortDate(long time, TimeZone zone) {
        SimpleDateFormat format = new SimpleDateFormat("EE d.M.", GERMAN);
        format.setTimeZone(zone);
        return format.format(new Date(time));
    }

    // ---- Helpers -------------------------------------------------------------------------------------------------

    /** "#RRGGBB" to an opaque color, or the fallback. */
    static int parseColor(String text, int fallback) {
        if (text == null || !text.matches("#[0-9a-fA-F]{6}")) return fallback;
        return 0xFF000000 | Integer.parseInt(text.substring(1), 16);
    }

    static Map<?, ?> map(Object value) {
        return value instanceof Map ? (Map<?, ?>) value : Collections.emptyMap();
    }

    static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int num(String text) {
        return Integer.parseInt(text);
    }
}
