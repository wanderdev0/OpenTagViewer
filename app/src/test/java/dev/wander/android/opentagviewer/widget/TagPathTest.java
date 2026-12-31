package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import dev.wander.android.opentagviewer.widget.TagPath.Line;
import dev.wander.android.opentagviewer.widget.Viewport.Margins;

/** What a tag's positions become as lines. */
public class TagPathTest {
    private static final long HOUR = 3_600_000L;
    private static final long START = 1_000 * HOUR;
    private static final long END = START + 24 * HOUR;

    private final List<Position> positions = new ArrayList<>();

    private TagPathTest at(final double hour, final double latitude, final double longitude) {
        this.positions.add(new Position(START + (long) (hour * HOUR), latitude, longitude));
        return this;
    }

    private Viewport viewport() {
        return Viewport.around(this.positions, 800, 600, 2.5f, new Margins(0, 0, 0, 0),
                2 / 3f, 0);
    }

    private List<Line> lines() {
        return TagPath.of(this.positions, this.viewport(), START, END, 2f).getLines();
    }

    @Test
    public void noPositionsAndOnePositionAreNoLine() {
        assertTrue(TagPath.of(List.of(), this.at(1, 48, 2).viewport(), START, END, 2f)
                .getLines().isEmpty());
        assertTrue(this.lines().isEmpty());
    }

    @Test
    public void theLineRunsFromTheOldestToTheNewest() {
        final List<Line> lines = this.at(1, 48.80, 2.30).at(2, 48.85, 2.30).at(3, 48.85, 2.40).lines();

        assertEquals(2, lines.size());
        assertEquals(lines.get(0).getToX(), lines.get(1).getFromX(), 0);
        assertEquals(this.viewport().x(2.40), lines.get(1).getToX(), 0);
        assertTrue(lines.get(0).getRecency() < lines.get(1).getRecency());
        assertEquals(3 / 24f, lines.get(1).getRecency(), 0.001);
    }

    @Test
    public void aGapOfMoreThanSixHoursIsAGuess() {
        final List<Line> lines = this.at(1, 48.80, 2.30).at(2, 48.85, 2.30)
                .at(8.1, 48.85, 2.40).at(9, 48.80, 2.40).lines();

        assertEquals(3, lines.size());
        assertFalse(lines.get(0).isGuess());
        assertTrue(lines.get(1).isGuess());
        assertFalse(lines.get(2).isGuess());
    }

    @Test
    public void sixHoursExactlyIsNot() {
        assertFalse(this.at(1, 48.80, 2.30).at(7, 48.85, 2.30).lines().get(0).isGuess());
    }

    @Test
    public void aTagThatLayStillAndReportedWasNotSilent() {
        this.at(0, 48.80, 2.30);
        for (int hour = 1; hour <= 10; hour++) {
            this.at(hour, 48.85, 2.30);
        }
        final List<Line> lines = this.at(11, 48.85, 2.40).lines();

        assertEquals(2, lines.size());
        assertFalse("ten hours in one place were drawn as a gap", lines.get(1).isGuess());
    }

    @Test
    public void aSilentTagThatDidNotMoveIsNoLineAtAll() {
        assertTrue(this.at(1, 48.85, 2.30).at(20, 48.85, 2.30).lines().isEmpty());
    }

    @Test
    public void aPointFarFromAllOthersIsStillDrawn() {
        final List<Line> lines = this.at(1, 48.850, 2.300).at(2, 48.851, 2.301)
                .at(3, 52.52, 13.40).at(4, 48.852, 2.302).lines();

        final float far = this.viewport().x(13.40);
        assertTrue(lines.stream().anyMatch(line -> line.getToX() == far));
    }

    @Test
    public void whatNobodyWouldSeeIsLeftOut() {
        // A thousand points along one street, each a hand's breadth off the line.
        for (int i = 0; i <= 1000; i++) {
            this.at(i / 100.0, 48.85 + (i % 2) * 0.000001, 2.30 + i * 0.0001);
        }
        assertEquals(1, this.lines().size());
    }

    @Test
    public void aCornerIsKept() {
        for (int i = 0; i <= 100; i++) {
            this.at(i / 100.0, 48.85, 2.30 + i * 0.0001);
        }
        for (int i = 0; i <= 100; i++) {
            this.at(1 + i / 100.0, 48.85 + i * 0.0001, 2.31);
        }
        assertEquals(2, this.lines().size());
    }

    @Test
    public void theWayOutAndBackIsNotTakenForStandingStill() {
        assertEquals(2, this.at(1, 48.85, 2.30).at(2, 48.85, 2.40).at(3, 48.85, 2.30).lines().size());
    }

    @Test
    public void aWeekOfReportsIsDrawnQuickly() {
        for (int i = 0; i < 20_000; i++) {
            this.at(i / 1000.0, 48.85 + Math.sin(i / 50.0) / 100, 2.30 + Math.cos(i / 70.0) / 100);
        }
        assertTrue(this.lines().size() > 100);
    }
}
