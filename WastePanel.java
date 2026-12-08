// SPDX-License-Identifier: Apache-2.0
package wasteschedule;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import me.jxl.kiosk.plugins.KsTheme;
import me.jxl.kiosk.plugins.OverlayFactory;

/** The native overlay: a header and one tile or row per bin with its icon and next pickup. */
final class WastePanel implements OverlayFactory {
    interface Listener {
        void onClose();
        void onRefresh();
    }

    private final Listener listener;
    private volatile Snapshot snapshot;
    private volatile int scale = 100;
    // Only touched on the main thread.
    private LinearLayout root;
    private KsTheme theme;

    WastePanel(Listener listener, Snapshot initial) {
        this.listener = listener;
        this.snapshot = initial;
    }

    /** Hands new content to the view, if one is showing. Safe from any thread. */
    void update(Snapshot next) {
        snapshot = next;
        final LinearLayout view = root;
        if (view != null) view.post(this::render);
    }

    void setScale(int percent) {
        scale = Math.max(50, Math.min(200, percent));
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
        panel.setPadding(pad, t.px(14), pad, pad);
        panel.addView(header(context, t, data), matchWidth());

        if (!data.message.isEmpty()) {
            TextView message = text(context, t, data.message, 15, 400, data.error ? "error" : "onSurfaceVariant");
            message.setGravity(Gravity.CENTER);
            message.setPadding(0, t.px(20), 0, t.px(8));
            panel.addView(message, matchWidth());
            return;
        }

        if (data.tiles) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < data.items.size(); i++) {
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
                if (i > 0) params.leftMargin = t.px(10);
                row.addView(tile(context, t, data.items.get(i)), params);
            }
            LinearLayout.LayoutParams params = matchWidth();
            params.topMargin = t.px(12);
            panel.addView(row, params);
        } else {
            for (int i = 0; i < data.items.size(); i++) {
                LinearLayout.LayoutParams params = matchWidth();
                params.topMargin = t.px(i == 0 ? 12 : 8);
                panel.addView(line(context, t, data.items.get(i)), params);
            }
        }
    }

    private View header(Context context, KsTheme t, Snapshot data) {
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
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
        View refresh = icon(context, t, "mdi:refresh", "↻");
        refresh.setOnClickListener(v -> listener.onRefresh());
        header.addView(refresh, new LinearLayout.LayoutParams(t.px(44), t.px(44)));
        View close = icon(context, t, "mdi:close", "✕");
        close.setOnClickListener(v -> listener.onClose());
        header.addView(close, new LinearLayout.LayoutParams(t.px(44), t.px(44)));
        return header;
    }

    /** A tile: big bin, name, when and the date. */
    private View tile(Context context, KsTheme t, Snapshot.Item item) {
        LinearLayout tile = new LinearLayout(context);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(t.px(8), t.px(14), t.px(8), t.px(12));
        tile.setBackground(background(t, item));
        int size = t.px(64 * scale / 100f);
        tile.addView(bin(context, t, item, size), new LinearLayout.LayoutParams(size, size));
        TextView name = centered(text(context, t, item.name, 13.5f, 600, onTile(item, false)));
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, t.px(8), 0, 0);
        tile.addView(name, matchWidth());
        tile.addView(centered(text(context, t, item.relative, 17, 700, onTile(item, true))), matchWidth());
        if (!item.date.isEmpty()) tile.addView(centered(text(context, t, item.date, 12.5f, 400, onTile(item, false))), matchWidth());
        return tile;
    }

    /** A row: bin on the left, name and date, when on the right. */
    private View line(Context context, KsTheme t, Snapshot.Item item) {
        LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(t.px(12), t.px(10), t.px(16), t.px(10));
        line.setBackground(background(t, item));
        int size = t.px(44 * scale / 100f);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(size, size);
        iconParams.rightMargin = t.px(14);
        line.addView(bin(context, t, item, size), iconParams);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(context, t, item.name, 15.5f, 600, onTile(item, false));
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        body.addView(name);
        if (!item.date.isEmpty()) body.addView(text(context, t, item.date, 13, 400, onTile(item, false)));
        line.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        line.addView(text(context, t, item.relative, 16.5f, 700, onTile(item, true)));
        return line;
    }

    // ---- Helpers ---------------------------------------------------------------------------------------------------

    private View bin(Context context, KsTheme t, Snapshot.Item item, int size) {
        ImageView image = new ImageView(context);
        BinIcon icon = new BinIcon(item.color, role(t, "outline", "onSurfaceVariant"), size);
        if (!item.known) icon.setAlpha(110);
        image.setImageDrawable(icon);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return image;
    }

    private Drawable background(KsTheme t, Snapshot.Item item) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(t.px(t.radiusRow()));
        background.setColor(role(t, item.soon ? "primaryContainer" : "surfaceContainerHighest", "surface"));
        return background;
    }

    private static String onTile(Snapshot.Item item, boolean emphasis) {
        if (item.soon) return "onPrimaryContainer";
        if (!item.known) return "onSurfaceVariant";
        return emphasis ? "onSurface" : "onSurfaceVariant";
    }

    private TextView text(Context context, KsTheme t, String value, float sp, int weight, String colorRole) {
        TextView view = new TextView(context);
        view.setText(value);
        t.styleText(view, sp * scale / 100f, weight, "onSurface");
        view.setTextColor(role(t, colorRole, "onSurface"));
        return view;
    }

    private static TextView centered(TextView view) {
        view.setGravity(Gravity.CENTER);
        return view;
    }

    /** A Material Design Icon from KS, or the fallback text on releases without icons. */
    private View icon(Context context, KsTheme t, String name, String fallback) {
        Drawable drawable = null;
        try {
            drawable = t.icon(name, "onSurfaceVariant");
        } catch (LinkageError | IllegalArgumentException ignored) {
            // Older Kiosk Satellite releases have no icon set.
        }
        if (drawable != null) {
            ImageView image = new ImageView(context);
            image.setImageDrawable(drawable);
            image.setScaleType(ImageView.ScaleType.CENTER);
            return image;
        }
        return centered(text(context, t, fallback, 18, 500, "onSurfaceVariant"));
    }

    private static LinearLayout.LayoutParams matchWidth() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    /** A color role, or the fallback on releases that do not have that role. */
    private static int role(KsTheme t, String name, String fallback) {
        return t.colors().containsKey(name) ? t.color(name) : t.color(fallback);
    }
}
