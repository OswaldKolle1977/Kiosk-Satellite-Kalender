// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

/**
 * Vertical scrolling and taps for the dashboard card, without Android: a finger that moves further than the slop
 * scrolls, one that lifts before that taps, and a quick lift keeps the list moving and slows it down.
 */
final class Scroller {
    /** Pixels a finger moves before a touch counts as scrolling. */
    private final float slop;
    private float offset;
    private float content;
    private float viewport;
    // The touch under way.
    private boolean down;
    private boolean dragging;
    private float downY;
    private float downOffset;
    private float lastY;
    private long lastTime;
    private float velocity;
    // A fling after the finger lifted, in pixels a second.
    private float fling;
    private long flingTime;

    Scroller(float slop) {
        this.slop = slop;
    }

    float offset() { return offset; }

    boolean scrollable() { return content > viewport + 0.5f; }

    boolean flinging() { return fling != 0; }

    /** The list's full height and the visible height. Keeps the offset inside. */
    void setSize(float content, float viewport) {
        this.content = Math.max(0, content);
        this.viewport = Math.max(0, viewport);
        offset = clamp(offset);
    }

    void down(float y, long nanos) {
        down = true;
        dragging = false;
        downY = y;
        lastY = y;
        lastTime = nanos;
        downOffset = offset;
        velocity = 0;
        fling = 0;
    }

    /** True when the list moved. */
    boolean move(float y, long nanos) {
        if (!down) return false;
        if (!dragging && Math.abs(y - downY) > slop) dragging = true;
        if (!dragging) return false;
        float dt = (nanos - lastTime) / 1e9f;
        if (dt > 0) {
            float now = (lastY - y) / dt;
            velocity = velocity == 0 ? now : velocity * 0.4f + now * 0.6f;
        }
        lastY = y;
        lastTime = nanos;
        float before = offset;
        offset = clamp(downOffset + (downY - y));
        return offset != before;
    }

    /** True when the touch was a tap, at {@code y} in the viewport. */
    boolean up(float y, long nanos) {
        if (!down) return false;
        down = false;
        if (!dragging) return true;
        dragging = false;
        // A finger that rested before lifting does not fling.
        boolean recent = (nanos - lastTime) < 100_000_000L;
        fling = recent && Math.abs(velocity) > 50 ? velocity : 0;
        flingTime = nanos;
        return false;
    }

    void cancel() {
        down = false;
        dragging = false;
    }

    /** Moves a fling on to {@code nanos}. True while it still runs. */
    boolean step(long nanos) {
        if (fling == 0) return false;
        float dt = Math.min(0.05f, Math.max(0, (nanos - flingTime) / 1e9f));
        flingTime = nanos;
        float before = offset;
        offset = clamp(offset + fling * dt);
        fling *= (float) Math.pow(0.05, dt);
        if (Math.abs(fling) < 20 || offset == before && dt > 0) fling = 0;
        return fling != 0;
    }

    /** The content position under {@code y} in the viewport. */
    float contentY(float y) {
        return y + offset;
    }

    private float clamp(float value) {
        return Math.max(0, Math.min(Math.max(0, content - viewport), value));
    }
}
