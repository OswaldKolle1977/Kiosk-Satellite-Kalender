// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import me.jxl.kiosk.plugins.CardRenderer;
import me.jxl.kiosk.plugins.CardSurface;

/**
 * Draws the event list of the dashboard card into a texture, so the list scrolls when it is longer than the card and
 * a tap opens the details of the event under the finger. The look follows the card template: day and time on the
 * left, the calendar's dot, then the title and details, the next event tinted, thin lines between the rows.
 */
final class AgendaRenderer implements CardRenderer {
    /** Where the renderer gets its rows and reports taps. */
    interface Source {
        List<Agenda.Item> cardItems();
        void onCardTap(String key);
    }

    private final Source source;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Scroller scroller;
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private float density;
    // Options from the template's args.
    private int text = 0xFFFFFFFF;
    private int muted = 0xFF9AA6B2;
    private int primary = 0xFF5AA9FF;
    private boolean showColors = true;
    private boolean showDetail = true;
    // Laid out rows, top and bottom in content pixels.
    private List<Agenda.Item> items = Collections.emptyList();
    private final List<Row> rows = new ArrayList<>();
    private int laidOutWidth = -1;

    /** One row as laid out: the lines of its title and where it sits. */
    static final class Row {
        final Agenda.Item item;
        final List<String> title;
        final String detail;
        final float top;
        final float bottom;

        Row(Agenda.Item item, List<String> title, String detail, float top, float bottom) {
            this.item = item;
            this.title = title;
            this.detail = detail;
            this.top = top;
            this.bottom = bottom;
        }
    }

    AgendaRenderer(Source source, CardSurface surface, Map<String, Object> args) {
        this.source = source;
        this.density = Math.max(0.5f, surface.density());
        this.scroller = new Scroller(8 * density);
        onArgs(surface, args);
    }

    // ---- Callbacks, on the card render thread ----------------------------------------------------------------------

    @Override public void onArgs(CardSurface surface, Map<String, Object> args) {
        text = color(args.get("text"), text);
        muted = color(args.get("muted"), muted);
        primary = color(args.get("primary"), primary);
        showColors = !Boolean.FALSE.equals(args.get("show_colors"));
        showDetail = !Boolean.FALSE.equals(args.get("show_location"));
        // "rev" changes with the events, so new rows come with it.
        laidOutWidth = -1;
        surface.requestFrame();
    }

    @Override public void onResize(CardSurface surface, int width, int height) {
        density = Math.max(0.5f, surface.density());
        laidOutWidth = -1;
    }

    @Override public void onTouch(CardSurface surface, int action, float x, float y) {
        long now = System.nanoTime();
        switch (action) {
            case CardSurface.TOUCH_DOWN:
                scroller.down(y, now);
                break;
            case CardSurface.TOUCH_MOVE:
                if (scroller.move(y, now)) surface.requestFrame();
                break;
            case CardSurface.TOUCH_UP:
                if (scroller.up(y, now)) {
                    Row row = rowAt(scroller.contentY(y));
                    if (row != null) source.onCardTap(row.item.key);
                } else {
                    surface.requestFrame();
                }
                break;
            default:
                scroller.cancel();
        }
    }

    @Override public void onFrame(CardSurface surface, long frameTimeNanos) {
        int width = surface.width();
        int height = surface.height();
        if (width <= 0 || height <= 0) return;
        List<Agenda.Item> latest = source.cardItems();
        if (latest != items || width != laidOutWidth) {
            items = latest;
            layout(width);
            laidOutWidth = width;
        }
        float content = rows.isEmpty() ? 0 : rows.get(rows.size() - 1).bottom;
        scroller.setSize(content, height);
        boolean moving = scroller.step(frameTimeNanos);

        Canvas canvas = surface.lockCanvas();
        if (canvas == null) return;
        try {
            canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR);
            draw(canvas, width, height);
        } finally {
            surface.unlockCanvasAndPost(canvas);
        }
        if (moving) surface.requestFrame();
    }

    // ---- Layout ----------------------------------------------------------------------------------------------------

    private float dp(float value) { return value * density; }

    private void layout(int width) {
        rows.clear();
        float y = dp(1);
        float bodyWidth = width - dp(12) - dp(116) - dp(14) - dp(10) - dp(14) - dp(12);
        for (Agenda.Item item : items) {
            font(18, false);
            List<String> title = wrap(item.summary, Math.max(dp(40), bodyWidth), 2);
            String detail = showDetail && !item.detail.isEmpty() ? item.detail : "";
            float body = (item.next && !item.nextLabel.isEmpty() ? dp(15) : 0) + title.size() * dp(23)
                + (detail.isEmpty() ? 0 : dp(17));
            float left = dp(15) + dp(item.allDay ? 22 : 28);
            float height = dp(20) + Math.max(body, left);
            rows.add(new Row(item, title, detail, y, y + height));
            y += height + dp(1);
        }
    }

    private Row rowAt(float contentY) {
        for (Row row : rows) if (contentY >= row.top && contentY < row.bottom) return row;
        return null;
    }

    // ---- Drawing ---------------------------------------------------------------------------------------------------

    private void draw(Canvas canvas, int width, int height) {
        float offset = scroller.offset();
        paint.setStyle(Paint.Style.FILL);
        // The line above the first row.
        line(canvas, 0, width, -offset);
        for (Row row : rows) {
            float top = row.top - offset;
            float bottom = row.bottom - offset;
            if (bottom < 0) continue;
            if (top > height) break;
            Agenda.Item item = row.item;
            if (item.next) {
                paint.setColor(withAlpha(primary, 0.14f));
                rect.set(0, top, width, bottom);
                canvas.drawRect(rect, paint);
            }
            float pad = dp(12);
            float mid = (top + bottom) / 2;

            // Day and time.
            float leftHeight = dp(15) + dp(item.allDay ? 22 : 28);
            float y = mid - leftHeight / 2;
            font(11, true);
            paint.setLetterSpacing(0.14f);
            paint.setColor(muted);
            canvas.drawText(ellipsize(item.day.toUpperCase(Locale.GERMANY), dp(116)), pad, y + dp(11), paint);
            paint.setLetterSpacing(0);
            font(item.allDay ? 17 : 22, false);
            paint.setColor(text);
            canvas.drawText(ellipsize(item.time, dp(116)), pad, y + dp(15) + dp(item.allDay ? 17 : 22), paint);

            // The calendar's dot.
            float dotX = pad + dp(116) + dp(14) + dp(5);
            if (showColors && !item.color.isEmpty()) {
                paint.setColor(Agenda.parseColor(item.color, muted));
                canvas.drawCircle(dotX, mid, dp(5), paint);
            }

            // Next label, title, detail.
            float x = dotX + dp(5) + dp(14);
            float available = width - x - pad;
            float body = (item.next && !item.nextLabel.isEmpty() ? dp(15) : 0) + row.title.size() * dp(23)
                + (row.detail.isEmpty() ? 0 : dp(17));
            y = mid - body / 2;
            if (item.next && !item.nextLabel.isEmpty()) {
                font(11, true);
                paint.setLetterSpacing(0.14f);
                paint.setColor(primary);
                canvas.drawText(ellipsize(item.nextLabel.toUpperCase(Locale.GERMANY), available), x, y + dp(11), paint);
                paint.setLetterSpacing(0);
                y += dp(15);
            }
            font(18, false);
            paint.setColor(text);
            for (String part : row.title) {
                canvas.drawText(part, x, y + dp(18), paint);
                y += dp(23);
            }
            if (!row.detail.isEmpty()) {
                font(12, false);
                paint.setColor(muted);
                canvas.drawText(ellipsize(row.detail, available), x, y + dp(13), paint);
            }
            line(canvas, 0, width, bottom);
        }
        // A thin bar on the right shows where the list is when it scrolls.
        if (scroller.scrollable() && !rows.isEmpty()) {
            float content = rows.get(rows.size() - 1).bottom;
            float bar = Math.max(dp(24), height * height / content);
            float top = (height - bar) * (offset / Math.max(1, content - height));
            paint.setColor(withAlpha(muted, 0.5f));
            rect.set(width - dp(4), top, width - dp(1), top + bar);
            canvas.drawRoundRect(rect, dp(2), dp(2), paint);
        }
    }

    private void line(Canvas canvas, float left, float right, float y) {
        paint.setColor(withAlpha(text, 0.12f));
        rect.set(left, y, right, y + Math.max(1, dp(1)));
        canvas.drawRect(rect, paint);
    }

    private void font(float size, boolean bold) {
        paint.setTypeface(bold ? medium : regular);
        paint.setTextSize(dp(size));
    }

    // ---- Text helpers ----------------------------------------------------------------------------------------------

    /** Up to {@code maxLines} lines that fit {@code width}, broken at spaces, the last one shortened with "…". */
    private List<String> wrap(String value, float width, int maxLines) {
        List<String> lines = new ArrayList<>();
        String rest = value.trim();
        while (!rest.isEmpty() && lines.size() < maxLines) {
            if (lines.size() == maxLines - 1 || paint.measureText(rest) <= width) {
                lines.add(ellipsize(rest, width));
                break;
            }
            int fit = paint.breakText(rest, true, width, null);
            int cut = rest.lastIndexOf(' ', Math.max(0, fit));
            if (cut <= 0) cut = Math.max(1, fit);
            lines.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (lines.isEmpty()) lines.add("");
        return lines;
    }

    private String ellipsize(String value, float width) {
        if (paint.measureText(value) <= width) return value;
        String dots = "…";
        int end = paint.breakText(value, true, Math.max(0, width - paint.measureText(dots)), null);
        return value.substring(0, Math.max(0, end)).trim() + dots;
    }

    /** "#rrggbbaa" as the app sends colors, also "#rrggbb". */
    static int color(Object value, int fallback) {
        if (!(value instanceof String)) return fallback;
        String s = ((String) value).trim();
        try {
            if (s.matches("#[0-9a-fA-F]{8}")) {
                long rgba = Long.parseLong(s.substring(1), 16);
                return (int) (((rgba & 0xFF) << 24) | (rgba >>> 8));
            }
            if (s.matches("#[0-9a-fA-F]{6}")) return 0xFF000000 | Integer.parseInt(s.substring(1), 16);
        } catch (NumberFormatException ignored) {
            // Falls through to the fallback.
        }
        return fallback;
    }

    private static int withAlpha(int color, float alpha) {
        int a = Math.round(((color >>> 24) & 0xFF) * alpha);
        return (a << 24) | (color & 0x00FFFFFF);
    }
}
