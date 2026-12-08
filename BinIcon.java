// SPDX-License-Identifier: Apache-2.0
package wasteschedule;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * A wheelie bin in the bin's own color: lid with handle, tapered body with two ribs and two wheels. Drawn on a 100 by
 * 100 grid scaled to the bounds, with an outline in a theme color so a black bin still shows on a dark panel.
 */
final class BinIcon extends Drawable {
    private final int color;
    private final int outline;
    private final int size;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rib = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path body = new Path();
    private final RectF rect = new RectF();
    private int alpha = 255;

    BinIcon(int color, int outline, int sizePx) {
        this.color = color;
        this.outline = outline;
        this.size = sizePx;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        rib.setStyle(Paint.Style.STROKE);
        rib.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        float side = Math.min(bounds.width(), bounds.height());
        float u = side / 100f;
        float x0 = bounds.left + (bounds.width() - side) / 2f;
        float y0 = bounds.top + (bounds.height() - side) / 2f;
        int lid = shade(color, 0.72f);
        int dark = shade(color, 0.55f);
        stroke.setStrokeWidth(Math.max(1f, 2.6f * u));
        stroke.setColor(withAlpha(outline));

        // Body: wider at the top, like a wheelie bin.
        body.reset();
        body.moveTo(x0 + 19 * u, y0 + 27 * u);
        body.lineTo(x0 + 81 * u, y0 + 27 * u);
        body.lineTo(x0 + 75 * u, y0 + 85 * u);
        body.quadTo(x0 + 74.5f * u, y0 + 88 * u, x0 + 71 * u, y0 + 88 * u);
        body.lineTo(x0 + 29 * u, y0 + 88 * u);
        body.quadTo(x0 + 25.5f * u, y0 + 88 * u, x0 + 25 * u, y0 + 85 * u);
        body.close();
        fill.setColor(withAlpha(color));
        canvas.drawPath(body, fill);
        canvas.drawPath(body, stroke);

        // Two ribs on the front.
        rib.setColor(withAlpha(dark));
        rib.setStrokeWidth(Math.max(1f, 3.2f * u));
        canvas.drawLine(x0 + 40 * u, y0 + 36 * u, x0 + 41 * u, y0 + 78 * u, rib);
        canvas.drawLine(x0 + 60 * u, y0 + 36 * u, x0 + 59 * u, y0 + 78 * u, rib);

        // Handle and lid.
        rect.set(x0 + 38 * u, y0 + 9 * u, x0 + 62 * u, y0 + 17 * u);
        fill.setColor(withAlpha(dark));
        canvas.drawRoundRect(rect, 3 * u, 3 * u, fill);
        canvas.drawRoundRect(rect, 3 * u, 3 * u, stroke);
        rect.set(x0 + 13 * u, y0 + 15 * u, x0 + 87 * u, y0 + 28 * u);
        fill.setColor(withAlpha(lid));
        canvas.drawRoundRect(rect, 4 * u, 4 * u, fill);
        canvas.drawRoundRect(rect, 4 * u, 4 * u, stroke);

        // Wheels.
        fill.setColor(withAlpha(0xFF2B2B2B));
        for (float cx : new float[] {31, 69}) {
            canvas.drawCircle(x0 + cx * u, y0 + 89 * u, 7.5f * u, fill);
            canvas.drawCircle(x0 + cx * u, y0 + 89 * u, 7.5f * u, stroke);
        }
    }

    private int withAlpha(int argb) {
        int a = ((argb >>> 24) * alpha) / 255;
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    static int shade(int argb, float factor) {
        int r = Math.round(((argb >> 16) & 0xFF) * factor);
        int g = Math.round(((argb >> 8) & 0xFF) * factor);
        int b = Math.round((argb & 0xFF) * factor);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    @Override public void setAlpha(int alpha) { this.alpha = alpha; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { fill.setColorFilter(filter); stroke.setColorFilter(filter); rib.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
}
