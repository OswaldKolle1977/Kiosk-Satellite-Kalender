// SPDX-License-Identifier: Apache-2.0
package upcomingevents;

/** Scrolling in the dashboard card: the slop, taps, drags, flings and the ends of the list. */
public final class ScrollerTest {
    public static void main(String[] args) {
        // The scroller alone.
        Scroller s = new Scroller(8);
        s.setSize(1000, 200);
        s.down(100, 0);
        assert !s.move(104, 10_000_000L) && s.offset() == 0 : "inside the slop nothing moves";
        assert s.up(104, 20_000_000L) : "a tap";
        s.down(150, 0);
        assert s.move(50, 50_000_000L) && s.offset() == 100 : s.offset();
        assert !s.up(50, 60_000_000L) : "a drag is no tap";
        assert s.flinging();
        long t = 60_000_000L;
        for (int i = 0; i < 200 && s.step(t += 16_000_000L); i++) { }
        assert !s.flinging() && s.offset() > 100 && s.offset() <= 800 : s.offset();
        // A finger moving down scrolls up, to the top and no further.
        s.down(0, 0);
        s.move(5000, 10_000_000L);
        assert s.offset() == 0 : "stops at the top";
        s.up(5000, 500_000_000L);
        // A finger moving up scrolls down, to the end and no further.
        s.down(1000, 0);
        s.move(-9000, 10_000_000L);
        assert s.offset() == 800 : "stops at the end: " + s.offset();
        s.up(-9000, 900_000_000L);
        s.setSize(100, 200);
        assert s.offset() == 0 && !s.scrollable();

        System.out.println("ScrollerTest passed");
    }
}
