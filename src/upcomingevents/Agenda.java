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
 * Turns the responses of Home Assistant's calendar.get_events into a list of items ready to draw. Plain Java without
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
        final String description;

        Event(String summary, String location, long start, long end, boolean allDay) {
            this(summary, location, start, end, allDay, "", "");
        }

        Event(String summary, String location, long start, long end, boolean allDay, String source) {
            this(summary, location, start, end, allDay, source, "");
        }

        Event(String summary, String location, long start, long end, boolean allDay, String source, String description) {
            this.summary = summary;
            this.location = location;
            this.start = start;
            this.end = Math.max(start, end);
            this.allDay = allDay;
            this.source = source == null ? "" : source;
            this.description = description == null ? "" : description;
        }

        /** Names the event in a dashboard link, the same as long as calendar, start and title stay. */
        String key() {
            return Long.toHexString((source + "|" + start + "|" + summary).hashCode() & 0xFFFFFFFFL);
        }

        @Override public int compareTo(Event other) {
            // All-day events first on a day, then by start time, then by title.
            if (start != other.start) return start < other.start ? -1 : 1;
            if (allDay != other.allDay) return allDay ? -1 : 1;
            int bySummary = summary.compareToIgnoreCase(other.summary);
            return bySummary != 0 ? bySummary : source.compareTo(other.source);
        }
    }

    /** One event as drawn: its day and time on the left, the title and details on the right. */
    static final class Item {
        /** "Heute", "Morgen", "Übermorgen" or the weekday and date, such as "Do 24.12.". */
        final String day;
        /** The local date as yyyy-MM-dd, for opening the KS calendar on it. */
        final String date;
        /** The start time, "ganztägig" or, for an event running since an earlier day, "bis 06:00". */
        final String time;
        final String summary;
        /** The location and, for events over several days, when they end. Empty when there is nothing. */
        final String detail;
        /** The color of the event's calendar as #RRGGBB, or empty. */
        final String color;
        final boolean allDay;
        final boolean ongoing;
        /** The first event in the list. */
        final boolean next;
        /** For the first event: "Als Nächstes · in 2 Tagen" or "Läuft gerade". Empty otherwise. */
        final String nextLabel;
        /** For the detail popup: the event's key, calendar, place, note, full date and time, and how soon. */
        final String key;
        final String source;
        final String location;
        final String description;
        final String when;
        final String relative;

        Item(String day, String date, String time, String summary, String detail, String color, boolean allDay,
                boolean ongoing, boolean next, String nextLabel) {
            this(day, date, time, summary, detail, color, allDay, ongoing, next, nextLabel, "", "", "", "", "", "");
        }

        Item(String day, String date, String time, String summary, String detail, String color, boolean allDay,
                boolean ongoing, boolean next, String nextLabel, String key, String source, String location,
                String description, String when, String relative) {
            this.day = day;
            this.date = date;
            this.time = time;
            this.summary = summary;
            this.detail = detail;
            this.color = color == null ? "" : color;
            this.allDay = allDay;
            this.ongoing = ongoing;
            this.next = next;
            this.nextLabel = nextLabel;
            this.key = key;
            this.source = source;
            this.location = location;
            this.description = description;
            this.when = when;
            this.relative = relative;
        }
    }

    private static final String[] WEEKDAYS = {"So", "Mo", "Di", "Mi", "Do", "Fr", "Sa"};
    private static final String[] DAY_NAMES = {"Sonntag", "Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag"};
    private static final String[] MONTHS = {"Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August",
        "September", "Oktober", "November", "Dezember"};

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
            parsed.add(new Event(summary, text(event.get("location")).trim(), start, end, allDay, entity,
                text(event.get("description")).trim()));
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
     * The events from {@code now} to the end of {@code days} local days, one item each, in time order. An event that
     * started earlier and is still running shows under today. At most {@code limit} items are kept, and the first is
     * marked as the next one.
     */
    static List<Item> items(List<Event> events, long now, int days, int limit, TimeZone zone, Map<String, String> colors) {
        long today = startOfDay(now, 0, zone);
        long windowEnd = startOfDay(now, days, zone);
        List<Item> result = new ArrayList<>();
        for (Event event : events) {
            if (result.size() >= limit) break;
            if (event.end <= now || event.start >= windowEnd) continue;
            long shown = Math.max(event.start, today);
            long shownDay = startOfDay(shown, 0, zone);
            boolean ongoing = event.start <= now && event.end > now;
            boolean first = result.isEmpty();
            String label = "";
            if (first) {
                int inDays = daysBetween(today, shownDay);
                label = ongoing && !event.allDay ? "Läuft gerade"
                    : "Als Nächstes · " + (inDays == 0 ? "heute" : inDays == 1 ? "morgen" : "in " + inDays + " Tagen");
            }
            String color = colors == null ? null : colors.get(event.source);
            result.add(new Item(dayName(shown, now, zone), dayKey(shown, zone), timeText(event, shownDay, zone),
                event.summary, detail(event, shownDay, zone), color, event.allDay, ongoing, first, label,
                event.key(), event.source, event.location, event.description, when(event, zone), relative(event, now, zone)));
        }
        return result;
    }

    /** A short line for the next event, such as "Morgen 09:00 · Zahnarzt". Empty when there is none. */
    static String next(List<Event> events, long now, int days, TimeZone zone) {
        long windowEnd = startOfDay(now, days, zone);
        for (Event event : events) {
            if (event.start < now || event.start >= windowEnd) continue;
            String when = dayName(event.start, now, zone);
            if (!event.allDay) when += " " + clock(event.start, zone);
            String line = when + " · " + event.summary;
            return line.length() > 512 ? line.substring(0, 512) : line;
        }
        return "";
    }

    /** "Heute", "Morgen", "Übermorgen" or the weekday and date, such as "Do 24.12.". */
    static String dayName(long time, long now, TimeZone zone) {
        int inDays = daysBetween(startOfDay(now, 0, zone), startOfDay(time, 0, zone));
        if (inDays == 0) return "Heute";
        if (inDays == 1) return "Morgen";
        if (inDays == 2) return "Übermorgen";
        return shortDate(time, zone);
    }

    /** Left column: the start time, "ganztägig", or for an event running since an earlier day, when it ends. */
    static String timeText(Event event, long shownDay, TimeZone zone) {
        if (event.allDay) return "ganztägig";
        boolean startsThatDay = startOfDay(event.start, 0, zone) == shownDay;
        if (startsThatDay) return clock(event.start, zone);
        boolean endsThatDay = startOfDay(event.end, 0, zone) == shownDay || event.end == startOfDay(shownDay, 1, zone);
        return endsThatDay ? "bis " + clock(event.end, zone) : "ganztägig";
    }

    /** Below the title: when an event over several days ends, and its location. */
    static String detail(Event event, long shownDay, TimeZone zone) {
        String until = "";
        if (event.allDay) {
            long lastDay = startOfDay(event.end - 1, 0, zone);
            if (lastDay > shownDay) until = "bis " + shortDate(lastDay, zone);
        } else {
            long endDay = startOfDay(event.end, 0, zone);
            boolean endsLater = endDay > shownDay && event.end != startOfDay(shownDay, 1, zone);
            if (endsLater) until = "bis " + shortDate(event.end, zone) + " " + clock(event.end, zone);
        }
        if (until.isEmpty()) return event.location;
        return event.location.isEmpty() ? until : until + " | " + event.location;
    }

    /** The full date and time, such as "Donnerstag, 10. Dezember · 17:00 – 18:00 Uhr". */
    static String when(Event event, TimeZone zone) {
        long startDay = startOfDay(event.start, 0, zone);
        if (event.allDay) {
            long lastDay = startOfDay(event.end - 1, 0, zone);
            if (lastDay > startDay) return longDate(event.start, zone) + " – " + longDate(lastDay, zone);
            return longDate(event.start, zone) + " · ganztägig";
        }
        String from = clock(event.start, zone);
        if (event.end == event.start) return longDate(event.start, zone) + " · " + from + " Uhr";
        boolean sameDay = startOfDay(event.end, 0, zone) == startDay || event.end == startOfDay(event.start, 1, zone);
        if (sameDay) return longDate(event.start, zone) + " · " + from + " – " + clock(event.end, zone) + " Uhr";
        return longDate(event.start, zone) + ", " + from + " Uhr – " + longDate(event.end, zone) + ", " + clock(event.end, zone) + " Uhr";
    }

    /** How soon: "in 20 Minuten", "in 3 Stunden", "heute", "morgen", "in 2 Tagen" or "läuft gerade". */
    static String relative(Event event, long now, TimeZone zone) {
        if (event.start <= now && event.end > now) return event.allDay ? "heute" : "läuft gerade, bis " + clock(event.end, zone) + " Uhr";
        if (event.end <= now) return "vorbei";
        int inDays = daysBetween(startOfDay(now, 0, zone), startOfDay(event.start, 0, zone));
        if (inDays == 0) {
            if (event.allDay) return "heute";
            long minutes = Math.max(1, (event.start - now + 59_999) / 60_000);
            if (minutes < 60) return minutes == 1 ? "in 1 Minute" : "in " + minutes + " Minuten";
            long hours = minutes / 60;
            return hours == 1 ? "in 1 Stunde" : "in " + hours + " Stunden";
        }
        return inDays == 1 ? "morgen" : "in " + inDays + " Tagen";
    }

    /** The weekday, day and month written out, such as "Donnerstag, 10. Dezember". */
    static String longDate(long time, TimeZone zone) {
        Calendar calendar = Calendar.getInstance(zone, GERMAN);
        calendar.setTimeInMillis(time);
        return DAY_NAMES[calendar.get(Calendar.DAY_OF_WEEK) - 1] + ", " + calendar.get(Calendar.DAY_OF_MONTH) + ". "
            + MONTHS[calendar.get(Calendar.MONTH)];
    }

    static int daysBetween(long fromMidnight, long toMidnight) {
        // Days are 23 or 25 hours long when the clocks change, rounding takes care of that.
        return (int) Math.round((toMidnight - fromMidnight) / 86_400_000.0);
    }

    static String clock(long time, TimeZone zone) {
        SimpleDateFormat format = new SimpleDateFormat("HH:mm", GERMAN);
        format.setTimeZone(zone);
        return format.format(new Date(time));
    }

    /** The weekday and date, such as "Do 24.12.", the same on every Android version. */
    static String shortDate(long time, TimeZone zone) {
        Calendar calendar = Calendar.getInstance(zone, GERMAN);
        calendar.setTimeInMillis(time);
        return String.format(Locale.ROOT, "%s %d.%d.", WEEKDAYS[calendar.get(Calendar.DAY_OF_WEEK) - 1],
            calendar.get(Calendar.DAY_OF_MONTH), calendar.get(Calendar.MONTH) + 1);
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
