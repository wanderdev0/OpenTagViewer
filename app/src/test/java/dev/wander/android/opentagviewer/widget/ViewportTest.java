package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import dev.wander.android.opentagviewer.widget.Viewport.Margins;
import dev.wander.android.opentagviewer.widget.Viewport.Tile;

/** Where places land on a widget's picture, and which tiles are under them. */
public class ViewportTest {
    private static final int WIDTH = 800;
    private static final int HEIGHT = 600;
    private static final float DENSITY = 2.5f;
    private static final Margins MARGINS = new Margins(50, 120, 50, 45);

    private static Position at(final double latitude, final double longitude) {
        return new Position(0, latitude, longitude);
    }

    private static Viewport around(final Position... places) {
        return Viewport.around(
                Arrays.asList(places), WIDTH, HEIGHT, DENSITY, MARGINS, 2 / 3f, 0);
    }

    private static void assertInside(final Viewport viewport, final Margins margins,
                                     final Position... places) {
        for (final Position place : places) {
            final float x = viewport.x(place.getLongitude());
            final float y = viewport.y(place.getLatitude());
            assertTrue(place + " is at x=" + x,
                    x >= margins.getLeft() - 1 && x <= WIDTH - margins.getRight() + 1);
            assertTrue(place + " is at y=" + y,
                    y >= margins.getTop() - 1 && y <= HEIGHT - margins.getBottom() + 1);
        }
    }

    @Test
    public void onePlaceIsInTheMiddleOfWhatTheMarginsLeave() {
        final Viewport viewport = around(at(48.8584, 2.2945));

        assertEquals(400, viewport.x(2.2945), 0.5);
        assertEquals(120 + (600 - 120 - 45) / 2f, viewport.y(48.8584), 0.5);
        assertEquals("no closer than a few streets", 256 * Math.pow(2, Viewport.CLOSEST_ZOOM)
                * DENSITY, viewport.getWorldPx(), 1);
    }

    @Test
    public void theSamePlaceTwiceIsTheSameAsOnce() {
        final Position place = at(48.8584, 2.2945);

        assertEquals(around(place).getWorldPx(), around(place, place, place).getWorldPx(), 0);
    }

    @Test
    public void everythingFitsInsideTheMarginsAndTouchesOneOfThem() {
        final Position[] places = {at(48.8584, 2.2945), at(48.8530, 2.3499), at(48.8867, 2.3431)};
        final Viewport viewport = around(places);

        assertInside(viewport, MARGINS, places);
        final float across = viewport.x(2.3499) - viewport.x(2.2945);
        final float down = viewport.y(48.8530) - viewport.y(48.8867);
        assertTrue("it could have been closer: " + across + " of 700, " + down + " of 435",
                Math.abs(across - 700) < 1 || Math.abs(down - 435) < 1);
    }

    @Test
    public void aLineStraightNorthFitsToo() {
        final Position[] places = {at(48.80, 2.30), at(48.90, 2.30)};
        assertInside(around(places), MARGINS, places);
    }

    @Test
    public void neighboursAcrossTheDateLineAreShownAsNeighbours() {
        final Position suva = at(-18.14, 178.44);
        final Position apia = at(-13.83, -171.77);
        final Viewport viewport = around(suva, apia);

        assertInside(viewport, MARGINS, suva, apia);
        assertTrue("east of the date line is to the right",
                viewport.x(-171.77) > viewport.x(178.44));
        assertTrue("a view of the whole world for two islands",
                viewport.getWorldPx() > 5 * WIDTH);
    }

    @Test
    public void placesAroundTheWorldStillFit() {
        final Position[] places = {at(64.1, -21.9), at(-41.3, 174.8), at(35.7, 139.7),
                at(-33.9, 18.4), at(40.7, -74.0)};
        for (final Position place : places) {
            final float x = around(places).x(place.getLongitude());
            assertTrue(place + " is at x=" + x, x >= 0 && x <= WIDTH);
        }
    }

    @Test
    public void highInTheNorthThereIsNoBandOfNothing() {
        for (final double latitude : new double[]{78.22, 84.9, 90, -90}) {
            final Position far = at(latitude, 15.6);
            final Viewport viewport = around(far, at(latitude > 0 ? 60 : -60, 15.6));
            assertTrue(Float.isFinite(viewport.y(latitude)));
            assertCovered(viewport);
        }
    }

    @Test
    public void marginsLargerThanThePictureAreShrunk() {
        final Viewport tiny = Viewport.around(
                List.of(at(48.85, 2.29), at(48.86, 2.35)), 120, 60, 1, MARGINS, 2 / 3f, 0);

        for (final double longitude : new double[]{2.29, 2.35}) {
            assertTrue(tiny.x(longitude) >= 0 && tiny.x(longitude) <= 120);
        }
        assertTrue(tiny.x(2.35) - tiny.x(2.29) >= 30);
    }

    // ------------------------------------------------------------------ tiles

    /** Every pixel is on exactly one tile. */
    private static void assertCovered(final Viewport viewport) {
        final List<Tile> tiles = viewport.tiles();
        for (int x = 1; x < WIDTH; x += 7) {
            for (int y = 1; y < HEIGHT; y += 7) {
                int under = 0;
                for (final Tile tile : tiles) {
                    if (x >= tile.getLeft() && x < tile.getLeft() + tile.getSize()
                            && y >= tile.getTop() && y < tile.getTop() + tile.getSize()) {
                        under++;
                    }
                }
                assertEquals("tiles under " + x + "," + y, 1, under);
            }
        }
    }

    @Test
    public void theTilesCoverThePictureAndNoneIsOutsideIt() {
        final Viewport viewport = around(at(48.8584, 2.2945), at(48.8530, 2.3499));
        assertCovered(viewport);

        for (final Tile tile : viewport.tiles()) {
            assertTrue("downloaded for nothing: " + tile,
                    tile.getLeft() < WIDTH && tile.getLeft() + tile.getSize() > 0
                            && tile.getTop() < HEIGHT && tile.getTop() + tile.getSize() > 0);
        }
    }

    @Test
    public void aTileIsReadableAndNotAllBlur() {
        for (double apart = 0.0005; apart < 60; apart *= 1.7) {
            final Viewport viewport = around(at(10, 10), at(10, 10 + apart));
            final float dp = viewport.tiles().get(0).getSize() / DENSITY;
            assertTrue(apart + " degrees apart: a tile is " + dp + " dp", dp > 140 && dp <= 291);
            assertTrue(viewport.tiles().size() <= 16);
        }
    }

    @Test
    public void theTileUnderAPlaceIsTheOneOpenStreetMapHasThere() {
        final Viewport viewport = around(at(48.8584, 2.2945));
        final float x = viewport.x(2.2945);
        final float y = viewport.y(48.8584);
        final List<Tile> under = new ArrayList<>();
        for (final Tile tile : viewport.tiles()) {
            if (x >= tile.getLeft() && x < tile.getLeft() + tile.getSize()
                    && y >= tile.getTop() && y < tile.getTop() + tile.getSize()) {
                under.add(tile);
            }
        }
        assertEquals(1, under.size());
        final int zoom = under.get(0).getSpot().getZoom();
        // The formula from https://wiki.openstreetmap.org/wiki/Slippy_map_tilenames
        final double n = Math.pow(2, zoom);
        final double latitude = Math.toRadians(48.8584);
        assertEquals((int) (n * (2.2945 + 180) / 360), under.get(0).getSpot().getX());
        assertEquals((int) (n * (1 - Math.log(Math.tan(latitude) + 1 / Math.cos(latitude))
                / Math.PI) / 2), under.get(0).getSpot().getY());
    }

    @Test
    public void tilesAcrossTheDateLineComeFromBothEndsOfTheWorld() {
        final Viewport viewport = around(at(-16.8, 179.99), at(-16.8, -179.99));
        assertCovered(viewport);

        final int last = (1 << viewport.tiles().get(0).getSpot().getZoom()) - 1;
        assertTrue(viewport.tiles().stream().anyMatch(tile -> tile.getSpot().getX() == 0));
        assertTrue(viewport.tiles().stream().anyMatch(tile -> tile.getSpot().getX() == last));
        assertTrue(viewport.tiles().stream()
                .allMatch(tile -> tile.getSpot().getX() >= 0 && tile.getSpot().getX() <= last));
    }
}
