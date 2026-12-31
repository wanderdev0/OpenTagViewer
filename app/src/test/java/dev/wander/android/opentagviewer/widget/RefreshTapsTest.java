package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import dev.wander.android.opentagviewer.widget.RefreshTaps.Tap;

/** How long "Updating" is believed, and what another tap comes to meanwhile. */
public class RefreshTapsTest {
    private static final long TAPPED = 50_000L;
    private static final long OVER = TAPPED + 180_000L;

    @Test
    public void updatingLastsThreeMinutesHoweverLongAndroidKeepsTheJob() {
        final RefreshTaps taps = new RefreshTaps();
        taps.started(1, TAPPED);

        assertEquals(180_000L, taps.updatingFor(1, TAPPED));
        assertEquals(1L, taps.updatingFor(1, OVER - 1));
        assertEquals(0L, taps.updatingFor(1, OVER));
        assertEquals(0L, taps.updatingFor(2, TAPPED));
    }

    @Test
    public void itEndsWithTheRefresh() {
        final RefreshTaps taps = new RefreshTaps();
        taps.started(1, TAPPED);
        taps.ended(1, TAPPED);

        assertEquals(0L, taps.updatingFor(1, TAPPED + 1));
    }

    @Test
    public void theEndOfAnOldRefreshIsNotThatOfTheNewOne() {
        final RefreshTaps taps = new RefreshTaps();
        taps.started(1, TAPPED);
        taps.started(1, OVER);
        taps.ended(1, TAPPED);

        assertTrue(taps.updatingFor(1, OVER + 1) > 0);
    }

    @Test
    public void aTapWithNothingGoingOnStarts() {
        assertEquals(Tap.START, RefreshTaps.judge(1, null, 0, TAPPED));
    }

    @Test
    public void aSecondTapOnTheSameWidgetIsIgnoredOnlyWhileTheFirstIsYoung() {
        assertEquals(Tap.ALREADY_ON_ITS_WAY, RefreshTaps.judge(1, 1, TAPPED, OVER - 1));
        assertEquals(Tap.START, RefreshTaps.judge(1, 1, TAPPED, OVER));
    }

    @Test
    public void aTapOnAnotherWidgetIsToldSo() {
        assertEquals(Tap.ANOTHER_WIDGET_IS_FIRST, RefreshTaps.judge(2, 1, TAPPED, OVER - 1));
        assertEquals(Tap.START, RefreshTaps.judge(2, 1, TAPPED, OVER));
    }
}
