package dev.wander.android.opentagviewer.widget;

import androidx.annotation.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Value;

/**
 * A tag's positions turned into lines to draw.
 *
 * <p><b>Nothing is judged and left out.</b> Exact repeats go, and points that would not move the
 * line by a visible amount. A point far from the others stays: it may be wrong, and it may be the
 * one that matters.
 */
@Getter
@AllArgsConstructor
final class TagPath {
    /** Longer than this without a position, and the line between is a guess. */
    static final long GAP_MS = 6 * 3_600_000L;

    /** One straight piece, in pixels. */
    @Value
    static class Line {
        float fromX;
        float fromY;
        float toX;
        float toY;
        /** 0 at the start of the period, 1 now. */
        float recency;
        /** Whether nothing is known about the way between the two ends. */
        boolean guess;
    }

    /** Oldest first. */
    private final List<Line> lines;

    /**
     * @param positions oldest first
     * @param tolerance how far, in pixels, a line may run beside a point it leaves out
     */
    static TagPath of(@NonNull final List<Position> positions, @NonNull final Viewport viewport,
                      final long start, final long end, final float tolerance) {
        final List<Line> lines = new ArrayList<>();
        List<Point> stretch = new ArrayList<>();
        Position before = null;

        for (final Position position : positions) {
            final Point point = new Point(viewport.x(position.getLongitude()),
                    viewport.y(position.getLatitude()), recency(position.getTime(), start, end));
            // Measured between reports and not between places, or a tag that lay still and
            // reported all night would look like one that was silent.
            if (before != null && position.getTime() - before.getTime() > GAP_MS) {
                final Point last = stretch.get(stretch.size() - 1);
                add(lines, stretch, tolerance);
                if (last.x != point.x || last.y != point.y) {
                    lines.add(new Line(last.x, last.y, point.x, point.y, point.recency, true));
                }
                stretch = new ArrayList<>();
            }
            if (before == null || stretch.isEmpty()
                    || before.getLatitude() != position.getLatitude()
                    || before.getLongitude() != position.getLongitude()) {
                stretch.add(point);
            }
            before = position;
        }
        add(lines, stretch, tolerance);
        return new TagPath(lines);
    }

    private static float recency(final long time, final long start, final long end) {
        return end <= start ? 1f
                : Math.max(0f, Math.min(1f, (float) (time - start) / (end - start)));
    }

    private static void add(final List<Line> lines, final List<Point> points, final float tolerance) {
        final List<Point> kept = simplified(points, tolerance);
        for (int i = 1; i < kept.size(); i++) {
            final Point from = kept.get(i - 1);
            final Point to = kept.get(i);
            lines.add(new Line(from.x, from.y, to.x, to.y, to.recency, false));
        }
    }

    /** Douglas-Peucker: keep a point when leaving it out would move the line visibly. */
    private static List<Point> simplified(final List<Point> points, final float tolerance) {
        if (points.size() < 3) {
            return points;
        }
        final boolean[] keep = new boolean[points.size()];
        keep[0] = true;
        keep[points.size() - 1] = true;
        // A list of ranges still to look at rather than recursion: a week can hold thousands.
        final Deque<int[]> ranges = new ArrayDeque<>();
        ranges.push(new int[]{0, points.size() - 1});
        while (!ranges.isEmpty()) {
            final int[] range = ranges.pop();
            int farthest = -1;
            double distance = tolerance;
            for (int i = range[0] + 1; i < range[1]; i++) {
                final double each = points.get(i).distanceTo(
                        points.get(range[0]), points.get(range[1]));
                if (each > distance) {
                    distance = each;
                    farthest = i;
                }
            }
            if (farthest >= 0) {
                keep[farthest] = true;
                ranges.push(new int[]{range[0], farthest});
                ranges.push(new int[]{farthest, range[1]});
            }
        }
        final List<Point> kept = new ArrayList<>();
        for (int i = 0; i < keep.length; i++) {
            if (keep[i]) {
                kept.add(points.get(i));
            }
        }
        return kept;
    }

    @AllArgsConstructor
    private static final class Point {
        private final float x;
        private final float y;
        private final float recency;

        /** To the piece of line between two points, not to the endless line through them. */
        private double distanceTo(final Point from, final Point to) {
            final double dx = to.x - from.x;
            final double dy = to.y - from.y;
            final double length = dx * dx + dy * dy;
            final double along = length == 0 ? 0 : Math.max(0, Math.min(1,
                    ((this.x - from.x) * dx + (this.y - from.y) * dy) / length));
            return Math.hypot(this.x - from.x - along * dx, this.y - from.y - along * dy);
        }
    }
}
