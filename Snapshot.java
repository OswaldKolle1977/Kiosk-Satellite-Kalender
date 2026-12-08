// SPDX-License-Identifier: Apache-2.0
package wasteschedule;

import java.util.Collections;
import java.util.List;

/** What the panel shows at one moment. Immutable, so the worker can hand it to the main thread. */
final class Snapshot {
    /** One bin as drawn. */
    static final class Item {
        final String name;
        final int color;
        final String relative;
        final String date;
        final boolean soon;
        final boolean known;

        Item(String name, int color, String relative, String date, boolean soon, boolean known) {
            this.name = name;
            this.color = color;
            this.relative = relative;
            this.date = date;
            this.soon = soon;
            this.known = known;
        }
    }

    final String title;
    final String subtitle;
    final List<Item> items;
    final boolean tiles;
    /** Shown instead of the bins when not empty. */
    final String message;
    final boolean error;

    Snapshot(String title, String subtitle, List<Item> items, boolean tiles, String message, boolean error) {
        this.title = title;
        this.subtitle = subtitle;
        this.items = items == null ? Collections.<Item>emptyList() : Collections.unmodifiableList(items);
        this.tiles = tiles;
        this.message = message == null ? "" : message;
        this.error = error;
    }

    static Snapshot message(String title, String subtitle, String message, boolean error) {
        return new Snapshot(title, subtitle, null, true, message, error);
    }
}
