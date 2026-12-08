// SPDX-License-Identifier: Apache-2.0
package wasteschedule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Matches calendar events to bins by keywords and finds each bin's next pickup. */
final class Pickups {
    /** One bin as the user set it up. */
    static final class Bin {
        final String key;
        final String name;
        final int color;
        final List<String> keywords;

        Bin(String key, String name, int color, String keywords) {
            this.key = key;
            this.name = name;
            this.color = color;
            List<String> words = new ArrayList<>();
            for (String word : keywords.split("[,;\\n]")) {
                String trimmed = word.trim().toLowerCase(Locale.GERMANY);
                if (!trimmed.isEmpty()) words.add(trimmed);
            }
            this.keywords = Collections.unmodifiableList(words);
        }

        boolean matches(String summary) {
            String text = summary.toLowerCase(Locale.GERMANY);
            for (String word : keywords) if (text.contains(word)) return true;
            return false;
        }
    }

    /** A bin's next pickup. {@code day} is local midnight, or -1 with {@code days} -1 when none is in the window. */
    static final class Next implements Comparable<Next> {
        final Bin bin;
        final long day;
        final int days;

        Next(Bin bin, long day, int days) {
            this.bin = bin;
            this.day = day;
            this.days = days;
        }

        boolean known() { return days >= 0; }

        @Override public int compareTo(Next other) {
            if (known() != other.known()) return known() ? -1 : 1;
            return Integer.compare(days, other.days);
        }
    }

    private Pickups() {}

    /**
     * The next pickup of every bin from today on, soonest first, bins without one last. A pickup today counts even
     * after its time, since the bin may still stand outside. Events that match no bin are ignored.
     */
    static List<Next> next(List<Agenda.Event> events, List<Bin> bins, long now, TimeZone zone) {
        long today = Agenda.startOfDay(now, 0, zone);
        List<Next> result = new ArrayList<>();
        for (Bin bin : bins) {
            long best = -1;
            for (Agenda.Event event : events) {
                long day = Agenda.startOfDay(event.start, 0, zone);
                if (day < today || (best >= 0 && day >= best) || !bin.matches(event.summary)) continue;
                best = day;
            }
            result.add(best < 0 ? new Next(bin, -1, -1) : new Next(bin, best, daysBetween(today, best)));
        }
        Collections.sort(result);
        return result;
    }

    static int daysBetween(long fromMidnight, long toMidnight) {
        // Days are 23 or 25 hours long when the clocks change, rounding takes care of that.
        return (int) Math.round((toMidnight - fromMidnight) / 86_400_000.0);
    }

    static String relative(int days) {
        if (days < 0) return "Kein Termin";
        if (days == 0) return "Heute";
        if (days == 1) return "Morgen";
        return "in " + days + " Tagen";
    }

    /** Names of the bins picked up in {@code days} days, such as "Gelbe Tonne, Blaue Tonne". Empty for none. */
    static String namesOn(List<Next> next, int days) {
        StringBuilder names = new StringBuilder();
        for (Next item : next) {
            if (item.days != days) continue;
            if (names.length() > 0) names.append(", ");
            names.append(item.bin.name);
        }
        return names.toString();
    }

    /** "#RRGGBB" to an opaque color, or the fallback. */
    static int parseColor(String text, int fallback) {
        if (text == null || !text.matches("#[0-9a-fA-F]{6}")) return fallback;
        return 0xFF000000 | Integer.parseInt(text.substring(1), 16);
    }
}
