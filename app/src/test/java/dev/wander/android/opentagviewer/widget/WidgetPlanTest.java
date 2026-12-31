package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** What fits in which size, and how large its picture may be. */
public class WidgetPlanTest {

    @Test
    public void theSmallestWidgetIsMapAndStatusLine() {
        final WidgetPlan plan = WidgetPlan.of(110, 110, 4);

        assertEquals(0, plan.getRows());
        assertEquals("nothing says +4 where there is no row for it", 0, plan.getMore());
        assertEquals(110 - WidgetPlan.STATUS_DP, plan.mapHeightDp());
    }

    @Test
    public void aLargerOneNamesTheTagsItHasRoomFor() {
        final WidgetPlan plan = WidgetPlan.of(380, 340, 3);

        assertEquals(3, plan.getColumns());
        assertEquals("three tags need one row", 1, plan.getRows());
        assertEquals(3, plan.getNamed());
        assertEquals(0, plan.getMore());
    }

    @Test
    public void theLastPlaceCountsTheRest() {
        final WidgetPlan plan = WidgetPlan.of(250, 220, 10);

        assertEquals(2, plan.getColumns());
        assertEquals(2, plan.getRows());
        assertEquals(3, plan.getNamed());
        assertEquals(7, plan.getMore());
    }

    @Test
    public void onePlaceForSeveralTagsIsLeftToTheMap() {
        final WidgetPlan plan = WidgetPlan.of(170, 190, 5);

        assertEquals("it would only say +5", 0, plan.getRows());
        assertEquals(190 - WidgetPlan.STATUS_DP, plan.mapHeightDp());
        assertEquals("but a single tag has its name there", 1,
                WidgetPlan.of(170, 190, 1).getNamed());
    }

    @Test
    public void theMapKeepsHalfOfEverySizeAndEveryTagIsCounted() {
        for (int width = 110; width < 900; width += 37) {
            for (int height = 110; height < 900; height += 37) {
                for (int tags = 0; tags < 30; tags++) {
                    final WidgetPlan plan = WidgetPlan.of(width, height, tags);
                    assertTrue(width + "x" + height, plan.mapHeightDp() * 2 >= height - 1);
                    if (plan.getRows() > 0) {
                        assertTrue("only a number: " + width + "x" + height + ", " + tags + " tags",
                                plan.getNamed() > 0);
                        assertEquals(tags, plan.getNamed() + plan.getMore());
                        assertTrue(plan.getNamed() + (plan.getMore() > 0 ? 1 : 0)
                                <= plan.getRows() * plan.getColumns());
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ the picture

    @Test
    public void fourPicturesStayWithinHalfOfWhatAndroidAllows() {
        final int[][] screens = {{720, 1600}, {1080, 2400}, {1440, 3120}, {1600, 2560}};
        for (final int[] screen : screens) {
            final long allowed = (long) screen[0] * screen[1] * 6;
            final long each = PictureBudget.total(screen[0], screen[1]) / 4;
            long total = 0;
            for (final int[] size : new int[][]{{screen[0], screen[1] / 2}, {screen[1], screen[0]}}) {
                final PictureBudget picture = PictureBudget.of(size[0], size[1], each);
                total += 2L * picture.getWidth() * picture.getHeight()
                        * (picture.isFullColour() ? 4 : 2);
            }
            assertTrue(total + " of " + allowed, total <= allowed / 2);
        }
    }

    @Test
    public void sharpnessIsKeptBeforeColour() {
        assertEquals(new PictureBudget(100, 50, true), PictureBudget.of(100, 50, 20_000));
        assertEquals(new PictureBudget(100, 50, false), PictureBudget.of(100, 50, 10_000));

        final PictureBudget smaller = PictureBudget.of(1000, 500, 250_000);
        assertFalse(smaller.isFullColour());
        assertEquals("its shape stays", 2.0,
                (double) smaller.getWidth() / smaller.getHeight(), 0.02);
    }
}
