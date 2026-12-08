// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import java.util.Collections;
import java.util.List;

/** What the panel and the card show at one moment. Immutable, so the worker can hand it to the main thread. */
final class Snapshot {
    final String title;
    /** Right of the title: how many events in how many days, and missing calendars. */
    final String summary;
    final List<Agenda.Item> items;
    /** Shown instead of the list when not empty: an empty week, a missing calendar or an error. */
    final String message;
    final boolean error;

    Snapshot(String title, String summary, List<Agenda.Item> items, String message, boolean error) {
        this.title = title;
        this.summary = summary;
        this.items = items == null ? Collections.<Agenda.Item>emptyList() : Collections.unmodifiableList(items);
        this.message = message == null ? "" : message;
        this.error = error;
    }

    static Snapshot message(String title, String summary, String message, boolean error) {
        return new Snapshot(title, summary, null, message, error);
    }
}
