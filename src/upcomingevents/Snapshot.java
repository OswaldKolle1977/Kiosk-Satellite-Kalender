// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import java.util.Collections;
import java.util.List;

/** What the panel shows at one moment. Immutable, so the worker can hand it to the main thread. */
final class Snapshot {
    final String title;
    final String subtitle;
    final List<Agenda.Day> days;
    /** Shown instead of the list when not empty: an empty week, a missing calendar or an error. */
    final String message;
    final boolean error;

    Snapshot(String title, String subtitle, List<Agenda.Day> days, String message, boolean error) {
        this.title = title;
        this.subtitle = subtitle;
        this.days = days == null ? Collections.<Agenda.Day>emptyList() : Collections.unmodifiableList(days);
        this.message = message == null ? "" : message;
        this.error = error;
    }

    static Snapshot message(String title, String subtitle, String message, boolean error) {
        return new Snapshot(title, subtitle, null, message, error);
    }
}
