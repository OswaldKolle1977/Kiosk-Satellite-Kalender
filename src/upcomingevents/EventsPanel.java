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

/** The native overlay: a card with a header and one row per event of the coming days. */
final class EventsPanel implements OverlayFactory {
    interface Listener {
        void onClose();
        void onRefresh();
        /** A tap on an event: show its details. */
        void onSelect(String key);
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
        panel.setPadding(0, t.px(14), 0, t.px(8));

        panel.addView(header(context, t, data), matchWidth());

        if (!data.message.isEmpty()) {
            TextView message = text(context, t, data.message, 15, 400, data.error ? "error" : "onSurfaceVariant");
            message.setGravity(Gravity.CENTER);
            int pad = t.px(t.inset());
            message.setPadding(pad, t.px(20), pad, t.px(16));
            panel.addView(message, matchWidth());
            return;
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.addView(divider(context, t), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, t.px(1))));
        for (Agenda.Item item : data.items) {
            list.addView(row(context, t, item), matchWidth());
            list.addView(divider(context, t), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, t.px(1))));
        }
        scroll.addView(list, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        panel.addView(scroll, matchWidth());
    }

    /** The title in spaced capitals, the summary on the right, then refresh and close. */
    private View header(Context context, KsTheme t, Snapshot data) {
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(t.px(t.inset()), 0, t.px(8), t.px(8));

        TextView title = text(context, t, data.title, 15, 600, "onSurface");
        title.setAllCaps(true);
        title.setLetterSpacing(0.18f);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        if (!data.summary.isEmpty()) {
            TextView summary = text(context, t, data.summary, 13, 400, "onSurfaceVariant");
            summary.setSingleLine(true);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.leftMargin = t.px(12);
            header.addView(summary, params);
        }

        View refresh = icon(context, t, "mdi:refresh", "onSurfaceVariant", "↻");
        refresh.setOnClickListener(v -> listener.onRefresh());
        header.addView(refresh, button(t));
        View close = icon(context, t, "mdi:close", "onSurfaceVariant", "✕");
        close.setOnClickListener(v -> listener.onClose());
        header.addView(close, button(t));
        return header;
    }

    /** One event: day and time on the left, the calendar's dot, then title and details. The next one is tinted. */
    private View row(Context context, KsTheme t, Agenda.Item item) {
        LinearLayout outer = new LinearLayout(context);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        if (item.next) {
            outer.setBackgroundColor(withAlpha(role(t, "primary", "onSurface"), 0.12f));
            View accent = new View(context);
            accent.setBackgroundColor(withAlpha(role(t, "primary", "onSurface"), 0.6f));
            outer.addView(accent, new LinearLayout.LayoutParams(t.px(3), LinearLayout.LayoutParams.MATCH_PARENT));
        }
        LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        int pad = t.px(t.inset());
        line.setPadding(item.next ? pad - t.px(3) : pad, t.px(10), pad, t.px(10));
        line.setOnClickListener(v -> listener.onSelect(item.key));

        LinearLayout when = new LinearLayout(context);
        when.setOrientation(LinearLayout.VERTICAL);
        TextView day = text(context, t, item.day, 11.5f, 500, "onSurfaceVariant");
        day.setAllCaps(true);
        day.setLetterSpacing(0.12f);
        day.setSingleLine(true);
        when.addView(day);
        TextView time = text(context, t, item.time, item.allDay ? 17 : 22, 400, "onSurface");
        time.setSingleLine(true);
        when.addView(time);
        line.addView(when, new LinearLayout.LayoutParams(t.px(scaled(120)), LinearLayout.LayoutParams.WRAP_CONTENT));

        int size = t.px(scaled(10));
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(size, size);
        dotParams.rightMargin = t.px(14);
        View dot = new View(context);
        if (showColors && !item.color.isEmpty()) {
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(Agenda.parseColor(item.color, 0xFF888888));
            dot.setBackground(shape);
        }
        line.addView(dot, dotParams);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        if (item.next && !item.nextLabel.isEmpty()) {
            TextView label = text(context, t, item.nextLabel, 11.5f, 600, "primary");
            label.setAllCaps(true);
            label.setLetterSpacing(0.12f);
            label.setSingleLine(true);
            body.addView(label);
        }
        TextView summary = text(context, t, item.summary, 18, 400, "onSurface");
        summary.setMaxLines(2);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        body.addView(summary);
        if (!item.detail.isEmpty()) {
            TextView detail = text(context, t, item.detail, 12.5f, 400, "onSurfaceVariant");
            detail.setTypeface(t.typeface(400), Typeface.ITALIC);
            detail.setSingleLine(true);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            body.addView(detail);
        }
        line.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        outer.addView(line, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return outer;
    }

    private View divider(Context context, KsTheme t) {
        View line = new View(context);
        line.setBackgroundColor(role(t, "outlineVariant", "onSurfaceVariant"));
        return line;
    }

    private static int withAlpha(int color, float alpha) {
        return (Math.round(alpha * 255) << 24) | (color & 0x00FFFFFF);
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
