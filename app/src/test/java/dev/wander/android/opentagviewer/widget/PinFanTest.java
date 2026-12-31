package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.wander.android.opentagviewer.widget.PinFan.Pin;
import dev.wander.android.opentagviewer.widget.PinFan.Point;

/** Pins in one place have to be readable one by one, and stand still between redraws. */
public class PinFanTest {
    private static final float RADIUS = 13;
    private static final float HEIGHT = 21;
    private static final Point HOME = new Point(200, 150);

    private static List<Pin> arrange(final List<Point> points) {
        return PinFan.arrange(points, RADIUS, HEIGHT);
    }

    private static double between(final Pin one, final Pin other) {
        return Math.hypot(one.getHeadX() - other.getHeadX(), one.getHeadY() - other.getHeadY());
    }

    @Test
    public void aPinAloneStandsUpright() {
        assertEquals(List.of(new Pin(200, 129, 0, false)), arrange(List.of(HOME)));
        assertEquals(List.of(), arrange(List.of()));
    }

    @Test
    public void noHeadInAFanCoversAnother() {
        for (int count = 2; count <= 20; count++) {
            final List<Pin> pins = arrange(Collections.nCopies(count, HOME));
            for (int i = 0; i < count; i++) {
                assertTrue(pins.get(i).isInAFan());
                for (int j = i + 1; j < count; j++) {
                    assertTrue(count + " pins: " + i + " and " + j + " are "
                                    + between(pins.get(i), pins.get(j)) + " apart",
                            between(pins.get(i), pins.get(j)) >= 2 * RADIUS);
                }
            }
        }
    }

    @Test
    public void threeAtHomeAreOneUprightAndOneToEachSide() {
        final List<Pin> pins = arrange(Collections.nCopies(3, HOME));

        assertEquals(0, pins.get(1).getLean(), 0.001);
        assertEquals(-pins.get(2).getLean(), pins.get(0).getLean(), 0.001);
        assertTrue(pins.get(0).getHeadX() < 200 && pins.get(2).getHeadX() > 200);
    }

    @Test
    public void nearlyTheSamePlaceIsAFanTooAndNoTwoCross() {
        final List<Pin> pins = arrange(List.of(new Point(206, 150), new Point(200, 152)));

        assertTrue("the one further right leans right", pins.get(0).getLean() > 0);
        assertTrue(pins.get(1).getLean() < 0);
        assertTrue(between(pins.get(0), pins.get(1)) >= 2 * RADIUS);
    }

    @Test
    public void thoseFartherAwayStandAsBefore() {
        final List<Pin> pins = arrange(List.of(HOME, new Point(300, 150), HOME));

        assertTrue(pins.get(0).isInAFan() && pins.get(2).isInAFan());
        assertEquals(new Pin(300, 129, 0, false), pins.get(1));
    }

    @Test
    public void theSamePositionsGiveTheSameFan() {
        final List<Point> points = new ArrayList<>(Collections.nCopies(4, HOME));
        points.add(new Point(210, 155));
        points.add(new Point(60, 60));

        final List<Pin> first = arrange(points);
        assertEquals(first, arrange(new ArrayList<>(points)));
        assertFalse(first.get(5).isInAFan());
    }
}
