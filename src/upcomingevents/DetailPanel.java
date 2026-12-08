// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import me.jxl.kiosk.plugins.KsTheme;
import me.jxl.kiosk.plugins.OverlayFactory;

/**
 * The popup with one event's details: the calendar's name in spaced capitals, the title, then labelled lines for
 * when (with how soon below), where and the note, inside a thin inner frame.
 */
final class DetailPanel implements OverlayFactory {
    interface Listener {
        void onCloseDetails();
        void onOpenDay(String date);
    }

    /** What the popup shows. Immutable, so any thread can hand it over. */
    static final class Detail {
        final String calendar;
        final String color;
        final String summary;
        final String when;
        final String relative;
        final String location;
        final String description;
        final String date;

        Detail(String calendar, String color, String summary, String when, String relative, String location,
                String description, String date) {
            this.calendar = calendar == null ? "" : calendar;
            this.color = color == null ? "" : color;
            this.summary = summary == null ? "" : summary;
            this.when = when == null ? "" : when;
            this.relative = relative == null ? "" : relative;
            this.location = location == null ? "" : location;
            this.description = description == null ? "" : description;
            this.date = date == null ? "" : date;
        }
    }

    private final Listener listener;
    private volatile Detail detail = new Detail("", "", "", "", "", "", "", "");
    private volatile int textScale = 100;
    // Only touched on the main thread.
    private LinearLayout root;
    private KsTheme theme;

    DetailPanel(Listener listener) {
        this.listener = listener;
    }

    Detail detail() { return detail; }

    void update(Detail next) {
        detail = next;
        final LinearLayout view = root;
        if (view != null) view.post(this::render);
    }

    void setTextScale(int percent) {
        textScale = Math.max(50, Math.min(200, percent));
    }

    @Override public View create(Context context, KsTheme theme) {
        this.theme = theme;
        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        render();
        return root;
    }

    @Override public void onThemeChanged(View view, KsTheme theme) {
        this.theme = theme;
        if (view == root) render();
    }

    @Override public void onDestroy(View view) {
        if (view == root) root = null;
    }

    // ---- Drawing, main thread only ---------------------------------------------------------------------------------

    private void render() {
        LinearLayout panel = root;
        KsTheme t = theme;
        if (panel == null || t == null) return;
        Context context = panel.getContext();
        Detail data = detail;
        panel.removeAllViews();
        panel.setBackground(t.card());
        int gap = t.px(7);
        panel.setPadding(gap, gap, gap, gap);

        // The thin frame just inside the card's edge.
        LinearLayout frame = new LinearLayout(context);
        frame.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable border = new GradientDrawable();
        border.setCornerRadius(t.px(Math.max(4, t.radiusCard() - 7)));
        border.setStroke(Math.max(1, t.px(1)), role(t, "outlineVariant", "onSurfaceVariant"));
        frame.setBackground(border);
        int pad = t.px(22);
        frame.setPadding(pad, t.px(16), t.px(10), t.px(20));
        panel.addView(frame, matchWidth());

        // Calendar name and close.
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView calendar = text(context, t, data.calendar, 15, 600, "primary");
        calendar.setAllCaps(true);
        calendar.setLetterSpacing(0.2f);
        calendar.setSingleLine(true);
        calendar.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(calendar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        View close = icon(context, t, "mdi:close", "onSurfaceVariant", "✕");
        close.setOnClickListener(v -> listener.onCloseDetails());
        header.addView(close, new LinearLayout.LayoutParams(t.px(44), t.px(44)));
        frame.addView(header, matchWidth());

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 0, t.px(12), 0);

        TextView summary = text(context, t, data.summary, 28, 500, "onSurface");
        LinearLayout.LayoutParams summaryParams = matchWidth();
        summaryParams.topMargin = t.px(2);
        summaryParams.bottomMargin = t.px(12);
        body.addView(summary, summaryParams);

        body.addView(line(context, t, "Wann", data.when, data.relative));
        if (!data.location.isEmpty()) body.addView(line(context, t, "Wo", data.location, ""));
        if (!data.description.isEmpty()) body.addView(line(context, t, "Notiz", data.description, ""));

        if (!data.date.isEmpty()) {
            TextView open = text(context, t, "Im Kalender öffnen", 14, 600, "primary");
            open.setAllCaps(true);
            open.setLetterSpacing(0.1f);
            open.setPadding(0, t.px(14), 0, t.px(4));
            open.setOnClickListener(v -> listener.onOpenDay(data.date));
            LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            openParams.leftMargin = t.px(scaled(64));
            body.addView(open, openParams);
        }
        scroll.addView(body, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        frame.addView(scroll, matchWidth());
    }

    /** A small spaced label on the left, the value beside it and an optional italic line below. */
    private View line(Context context, KsTheme t, String label, String value, String below) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, t.px(4), 0, t.px(4));

        TextView name = text(context, t, label, 11, 500, "onSurfaceVariant");
        name.setAllCaps(true);
        name.setLetterSpacing(0.18f);
        name.setSingleLine(true);
        name.setPadding(0, t.px(5), 0, 0);
        row.addView(name, new LinearLayout.LayoutParams(t.px(scaled(64)), LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout values = new LinearLayout(context);
        values.setOrientation(LinearLayout.VERTICAL);
        TextView main = text(context, t, value, 18, 400, "onSurface");
        values.addView(main);
        if (!below.isEmpty()) {
            TextView soon = text(context, t, below, 14, 400, "onSurfaceVariant");
            soon.setTypeface(t.typeface(400), Typeface.ITALIC);
            soon.setPadding(0, t.px(3), 0, 0);
            values.addView(soon);
        }
        row.addView(values, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    // ---- Helpers ---------------------------------------------------------------------------------------------------

    private TextView text(Context context, KsTheme t, String value, float sp, int weight, String colorRole) {
        TextView view = new TextView(context);
        view.setText(value);
        t.styleText(view, sp * textScale / 100f, weight, "onSurface");
        view.setTextColor(role(t, colorRole, "onSurface"));
        return view;
    }

    private View icon(Context context, KsTheme t, String name, String colorRole, String fallback) {
        Drawable drawable = null;
        try {
            drawable = t.icon(name, colorRole);
        } catch (LinkageError | IllegalArgumentException ignored) {
            // Older Kiosk Satellite releases have no icon set.
        }
        if (drawable != null) {
            ImageView image = new ImageView(context);
            image.setImageDrawable(drawable);
            image.setScaleType(ImageView.ScaleType.CENTER);
            return image;
        }
        TextView text = text(context, t, fallback, 18, 500, colorRole);
        text.setGravity(Gravity.CENTER);
        return text;
    }

    private int scaled(int dp) {
        return dp * textScale / 100;
    }

    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static int role(KsTheme t, String name, String fallback) {
        return t.colors().containsKey(name) ? t.color(name) : t.color(fallback);
    }
}
