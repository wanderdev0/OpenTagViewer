package dev.wander.android.opentagviewer.ui.login;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The row is 54 high at 236, on a screen whose usable part runs from 48 to 708. */
public class MenuPlacementTest {
    private static int nineLanguages(final int selected) {
        return MenuPlacement.top(236, 54, 46, selected, 9, 48, 708);
    }

    @Test
    public void theSelectedChoiceLiesCentredOnTheRow() {
        final int top = nineLanguages(1);
        assertEquals("centre of the second choice", 236 + 27, top + 46 + 23);
    }

    @Test
    public void theFirstChoiceCoversTheRowExactlyWhenTheyAreTheSameHeight() {
        assertEquals(290, MenuPlacement.top(290, 54, 54, 0, 3, 48, 708));
    }

    @Test
    public void aLateChoiceDoesNotPushTheMenuOffTheTop() {
        assertEquals(48, nineLanguages(8));
    }

    @Test
    public void aLowRowDoesNotPushTheMenuOffTheBottom() {
        assertEquals(708 - 3 * 54, MenuPlacement.top(690, 54, 54, 0, 3, 48, 708));
    }

    @Test
    public void aMenuTallerThanTheScreenStartsAtTheTop() {
        assertEquals(48, MenuPlacement.top(400, 54, 54, 2, 40, 48, 708));
    }
}
