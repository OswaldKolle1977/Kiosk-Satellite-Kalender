// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

import android.content.Context;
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

/** The native overlay: a card with a header and the events of the coming days, grouped by day. */
final class EventsPanel implements OverlayFactory {
    interface Listener {
        void onClose();
        void onRefresh();
        void onOpenDay(String date);
    }

    private final Listener listener;
    private volatile Snapshot snapshot;
    private volatile int textScale = 100;
    private volatile boolean showColors = true;
    // Only touched on the main thread.
    private LinearLayout root;
    private KsTheme theme;

    EventsPanel(Listener listener, Snapshot initial) {
        this.listener = listener;
        this.snapshot = initial;
    }

    /** Hands new content to the view, if one is showing. Safe from any thread. */
    void update(Snapshot next) {
        snapshot = next;
        final LinearLayout view = root;
        if (view != null) view.post(this::render);
    }

    void setTextScale(int percent) {
        textScale = Math.max(50, Math.min(200, percent));
    }

    void setShowColors(boolean show) {
        showColors = show;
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
        Snapshot data = snapshot;
        panel.removeAllViews();
        panel.setBackground(t.card());
        int pad = t.px(t.inset());
        panel.setPadding(pad, t.px(16), pad, t.px(16));

        panel.addView(header(context, t, data));

        if (!data.message.isEmpty()) {
            TextView message = text(context, t, data.message, 15, 400, data.error ? "error" : "onSurfaceVariant");
            message.setGravity(Gravity.CENTER);
            message.setPadding(0, t.px(24), 0, t.px(16));
            panel.addView(message, matchWidth());
            return;
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        boolean first = true;
        for (final Agenda.Day day : data.days) {
            TextView label = text(context, t, day.label, 13.5f, 600, "primary");
            label.setPadding(0, t.px(first ? 8 : 18), 0, t.px(6));
            label.setOnClickListener(v -> listener.onOpenDay(day.date));
            list.addView(label, matchWidth());
            for (Agenda.Row row : day.rows) list.addView(row(context, t, row), matchWidth());
            first = false;
        }
        scroll.addView(list, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        panel.addView(scroll, matchWidth());
    }

    private View header(Context context, KsTheme t, Snapshot data) {
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        View icon = icon(context, t, "mdi:calendar-month", "primary", null);
        if (icon != null) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(t.px(28), t.px(28));
            params.rightMargin = t.px(12);
            header.addView(icon, params);
        }

        LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(context, t, data.title, 18, 600, "onSurface");
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(title);
        if (!data.subtitle.isEmpty()) {
            TextView subtitle = text(context, t, data.subtitle, 12.5f, 400, "onSurfaceVariant");
            subtitle.setSingleLine(true);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            titles.addView(subtitle);
        }
        header.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        View refresh = icon(context, t, "mdi:refresh", "onSurfaceVariant", "↻");
        refresh.setOnClickListener(v -> listener.onRefresh());
        header.addView(refresh, button(t));
        View close = icon(context, t, "mdi:close", "onSurfaceVariant", "✕");
        close.setOnClickListener(v -> listener.onClose());
        header.addView(close, button(t));
        return header;
    }

    private View row(Context context, KsTheme t, Agenda.Row row) {
        LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setPadding(t.px(12), t.px(9), t.px(12), t.px(9));
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(t.px(t.radiusRow()));
        background.setColor(role(t, row.ongoing ? "primaryContainer" : "surfaceContainerHighest", "surface"));
        line.setBackground(background);

        if (showColors && !row.color.isEmpty()) {
            // A dot in the calendar's color, level with the first line.
            View dot = new View(context);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(Agenda.parseColor(row.color, 0xFF888888));
            dot.setBackground(shape);
            int size = t.px(scaled(10));
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(size, size);
            dotParams.topMargin = t.px(scaled(5));
            dotParams.rightMargin = t.px(10);
            line.addView(dot, dotParams);
        }

        TextView time = text(context, t, row.time, 13.5f, 500, row.ongoing ? "onPrimaryContainer" : "onSurfaceVariant");
        line.addView(time, new LinearLayout.LayoutParams(t.px(scaled(100)), LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView summary = text(context, t, row.summary, 15.5f, 500, row.ongoing ? "onPrimaryContainer" : "onSurface");
        summary.setMaxLines(2);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        body.addView(summary);
        if (!row.location.isEmpty()) {
            TextView location = text(context, t, row.location, 12.5f, 400, row.ongoing ? "onPrimaryContainer" : "onSurfaceVariant");
            location.setSingleLine(true);
            location.setEllipsize(TextUtils.TruncateAt.END);
            body.addView(location);
        }
        line.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        LinearLayout.LayoutParams params = matchWidth();
        params.bottomMargin = t.px(6);
        line.setLayoutParams(params);
        return line;
    }

    // ---- Helpers ---------------------------------------------------------------------------------------------------

    private TextView text(Context context, KsTheme t, String value, float sp, int weight, String colorRole) {
        TextView view = new TextView(context);
        view.setText(value);
        t.styleText(view, sp * textScale / 100f, weight, "onSurface");
        view.setTextColor(role(t, colorRole, "onSurface"));
        return view;
    }

    /** A Material Design Icon from KS, or the fallback text on releases without icons. */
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
        if (fallback == null) return null;
        TextView text = text(context, t, fallback, 18, 500, colorRole);
        text.setGravity(Gravity.CENTER);
        return text;
    }

    private LinearLayout.LayoutParams button(KsTheme t) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(t.px(44), t.px(44));
        params.leftMargin = t.px(2);
        return params;
    }

    private int scaled(int dp) {
        return dp * textScale / 100;
    }

    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    /** A color role, or the fallback on releases that do not have that role. */
    private static int role(KsTheme t, String name, String fallback) {
        return t.colors().containsKey(name) ? t.color(name) : t.color(fallback);
    }
}
