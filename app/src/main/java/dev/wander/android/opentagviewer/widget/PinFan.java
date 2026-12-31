package dev.wander.android.opentagviewer.widget;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.Value;

/**
 * Leans pins that would cover each other apart, like cards in a hand.
 *
 * <p>Everything at home is the ordinary case, and there only the top pin could be read. The points
 * of the pins stay where the tags are; only the heads move. The same positions always give the same
 * fan, so nothing jumps between two redraws.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PinFan {
    /** Closer than this many head radii, and one pin hides too much of the other. */
    private static final double TOO_CLOSE = 1.5;
    /** Heads next to each other in a fan may touch, and no more. */
    private static final double APART = 2.1;

    /** Where a tag is, in pixels. */
    @Value
    static class Point {
        float x;
        float y;
    }

    /** How one pin stands. */
    @Value
    static class Pin {
        /** The middle of its head. */
        float headX;
        float headY;
        /** Clockwise from upright, in degrees. */
        float lean;
        /** Whether it shares its place with others. */
        boolean inAFan;
    }

    /**
     * @param points in the order of the tags, which decides who stands where among equals
     * @param radius of a head
     * @param height from a pin's point to the middle of its head, when it stands alone
     * @return one for each point, in the same order
     */
    static List<Pin> arrange(final List<Point> points, final float radius, final float height) {
        final Pin[] pins = new Pin[points.size()];
        for (int i = 0; i < pins.length; i++) {
            if (pins[i] == null) {
                spread(together(points, i, radius * TOO_CLOSE), points, radius, height, pins);
            }
        }
        return List.of(pins);
    }

    /** This one, those too close to it, those too close to them, and so on. */
    private static List<Integer> together(
            final List<Point> points, final int first, final double tooClose) {
        final boolean[] found = new boolean[points.size()];
        final Deque<Integer> toLookAt = new ArrayDeque<>();
        final List<Integer> group = new ArrayList<>();
        found[first] = true;
        toLookAt.add(first);
        while (!toLookAt.isEmpty()) {
            final Point each = points.get(toLookAt.peek());
            group.add(toLookAt.remove());
            for (int i = 0; i < points.size(); i++) {
                final Point other = points.get(i);
                if (!found[i] && Math.hypot(other.getX() - each.getX(),
                        other.getY() - each.getY()) < tooClose) {
                    found[i] = true;
                    toLookAt.add(i);
                }
            }
        }
        return group;
    }

    private static void spread(final List<Integer> group, final List<Point> points,
                               final float radius, final float height, final Pin[] pins) {
        // From left to right as they lie, so that no two stems cross; as listed when they do not.
        group.sort(Comparator.<Integer>comparingDouble(i -> points.get(i).getX())
                .thenComparing(Comparator.naturalOrder()));

        final int count = group.size();
        // As narrow as the heads allow, and never more than once around.
        final double step = count == 1 ? 0 : Math.min(2 * Math.PI / count,
                2 * Math.asin(Math.min(1, APART * radius / 2 / height)));
        // Too many for that: longer stems instead.
        final double stem = count == 1 ? height
                : Math.max(height, APART * radius / 2 / Math.sin(step / 2));
        for (int i = 0; i < count; i++) {
            final double lean = (i - (count - 1) / 2.0) * step;
            final Point point = points.get(group.get(i));
            pins[group.get(i)] = new Pin((float) (point.getX() + stem * Math.sin(lean)),
                    (float) (point.getY() - stem * Math.cos(lean)),
                    (float) Math.toDegrees(lean), count > 1);
        }
    }
}
