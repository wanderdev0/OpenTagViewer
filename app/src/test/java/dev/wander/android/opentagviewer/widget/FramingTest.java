package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.wander.android.opentagviewer.widget.Viewport.Spot;
import dev.wander.android.opentagviewer.widget.Viewport.Tile;

/** What part of the map is shown: nothing under the buttons, and sharp where it can be. */
public class FramingTest {
    private static final float DP = 2.625f;
    private static final MapWidgetSettings SETTINGS = MapWidgetSettings.defaults();

    private static TagOnMap at(final double latitude, final double longitude) {
        return new TagOnMap("id", "name", 0, null, new Position(1, latitude, longitude), List.of(),
                true, null);
    }

    private static List<TagOnMap> atHome(final int count) {
        final List<TagOnMap> tags = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            tags.add(at(48.8584, 2.2945));
        }
        return tags;
    }

    private static PictureBudget picture(final int widthDp, final int heightDp) {
        return new PictureBudget(Math.round(widthDp * DP), Math.round(heightDp * DP), true);
    }

    // ------------------------------------------------------------------ the buttons

    private static void assertClear(final int widthDp, final int heightDp, final List<TagOnMap> tags) {
        final Viewport view = Framing.wanted(picture(widthDp, heightDp), widthDp, SETTINGS, tags);
        final String what = tags.size() + " tags on " + widthDp + "x" + heightDp;
        assertEquals(what + ": pins under the buttons", 0,
                Framing.underTheButtons(view, tags, DP));
        for (final PinFan.Pin pin : Framing.pins(view, tags, DP)) {
            assertTrue(what + ": a pin outside the picture",
                    pin.getHeadX() > 0 && pin.getHeadX() < view.getWidth()
                            && pin.getHeadY() > 0 && pin.getHeadY() < view.getHeight());
        }
    }

    @Test
    public void aFanAtHomeIsClearOfTheButtonsOnASmallWidget() {
        for (int width = 130; width <= 400; width += 15) {
            for (int height = 140; height <= 300; height += 20) {
                for (int count = 1; count <= 6; count++) {
                    assertClear(width, height, atHome(count));
                }
            }
        }
    }

    @Test
    public void soIsATagInTheFarNorthEastOfTheOthers() {
        for (final int[] size : new int[][]{{150, 140}, {170, 164}, {260, 160}, {360, 230}}) {
            assertClear(size[0], size[1],
                    List.of(at(48.85, 2.29), at(48.87, 2.36), at(48.851, 2.30)));
        }
    }

    // ------------------------------------------------------------------ sharp

    /** A phone that has every tile of these zoom levels and no others. */
    private static StoredTiles having(final int... zooms) {
        final Set<Integer> stored = new HashSet<>();
        for (final int zoom : zooms) {
            stored.add(zoom);
        }
        return new StoredTiles() {
            @Override
            public boolean has(final int zoom, final int x, final int y) {
                return stored.contains(zoom);
            }

            @Override
            public Bitmap stored(final int zoom, final int x, final int y) {
                throw new AssertionError("nothing is drawn here");
            }
        };
    }

    private static final PictureBudget SIZE = picture(360, 230);
    private static final List<TagOnMap> TAGS = List.of(at(48.8584, 2.2945), at(48.8606, 2.3376));

    private static Viewport stored(final StoredTiles tiles) {
        return Framing.stored(SIZE, 360, SETTINGS, TAGS, tiles);
    }

    private static int wantedZoom() {
        return Framing.wanted(SIZE, 360, SETTINGS, TAGS).tiles().get(0).getSpot().getZoom();
    }

    @Test
    public void withItsTilesTheViewIsTheWantedOne() {
        final int zoom = wantedZoom();
        assertEquals(Framing.wanted(SIZE, 360, SETTINGS, TAGS).getWorldPx(),
                stored(having(zoom, zoom - 1)).getWorldPx(), 0);
    }

    /** Tiles drawn at the size they always are, and not blown up. */
    @Test
    public void withoutThemItStepsBackToTheClosestSharpOne() {
        final Viewport wanted = Framing.wanted(SIZE, 360, SETTINGS, TAGS);
        for (int out = 1; out <= 3; out++) {
            final Viewport view = stored(having(wantedZoom() - out, wantedZoom() - out - 1));
            final Tile tile = view.tiles().get(0);
            assertEquals(wantedZoom() - out, tile.getSpot().getZoom());
            assertEquals("the same sharpness", wanted.tiles().get(0).getSize(), tile.getSize(), 0.5);
            for (final TagOnMap tag : TAGS) {
                final float x = view.x(tag.getNewest().getLongitude());
                assertTrue("a tag left the picture", x > 0 && x < SIZE.getWidth());
            }
        }
    }

    @Test
    public void notFurtherBackThanThreeLevelsAndNotToHalfAMap() {
        final double wanted = Framing.wanted(SIZE, 360, SETTINGS, TAGS).getWorldPx();
        assertEquals(wanted, stored(having(wantedZoom() - 4)).getWorldPx(), 0);

        final Spot missing = Framing.wanted(SIZE, 360, SETTINGS, TAGS).tiles().get(0).getSpot();
        final StoredTiles allButOne = new StoredTiles() {
            @Override
            public boolean has(final int zoom, final int x, final int y) {
                return !missing.equals(new Spot(zoom, x, y));
            }

            @Override
            public Bitmap stored(final int zoom, final int x, final int y) {
                return null;
            }
        };
        assertEquals(wanted / 2, stored(allButOne).getWorldPx(), 1);
    }
}
