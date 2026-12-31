package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import dev.wander.android.opentagviewer.widget.RefreshRun.Outcome;
import dev.wander.android.opentagviewer.widget.StatusLine.Facts;
import dev.wander.android.opentagviewer.widget.StatusLine.State;

/** The one line on the widget. It may never claim more than is known. */
public class StatusLineTest {
    private static final long MINUTE = 60_000L;
    private static final long NOW = 1_800_000_000_000L;

    /** A widget in good order, last updated twenty minutes ago. */
    private static Facts.FactsBuilder fine() {
        return Facts.builder().now(NOW).hasTags(true).hasPositions(true).canBeUpdated(true)
                .lastUpdated(NOW - 20 * MINUTE);
    }

    private static Facts.FactsBuilder tapped(final Outcome answer, final long minutesAgo) {
        return fine().answer(answer).answeredAt(NOW - minutesAgo * MINUTE);
    }

    private static State state(final Facts.FactsBuilder facts) {
        return StatusLine.of(facts.build()).getState();
    }

    @Test
    public void usuallyTheTimeOfTheLastUpdate() {
        final StatusLine line = StatusLine.of(fine().build());

        assertEquals(State.UPDATED, line.getState());
        assertEquals(NOW - 20 * MINUTE, line.getTime());
        assertEquals("it stays true", 0, line.getExpires());
    }

    @Test
    public void whatBlocksEverythingComesFirst() {
        assertEquals(State.NO_TAGS, state(fine().hasTags(false).updatingUntil(NOW + 1).sessionEnded(true)));
        assertEquals(State.UPDATING, state(fine().updatingUntil(NOW + 1).sessionEnded(true)));
        assertEquals(State.SESSION_ENDED, state(tapped(Outcome.NO_INTERNET, 0).sessionEnded(true)));
    }

    @Test
    public void updatingEndsByItselfAndSaysWhen() {
        assertEquals("or no redraw is asked for that would end it", NOW + MINUTE,
                StatusLine.of(fine().updatingUntil(NOW + MINUTE).build()).getExpires());
        assertEquals(State.UPDATED, state(fine().updatingUntil(NOW)));
    }

    @Test
    public void aTapTooSoonSaysUntilWhenAndOnlyUntilThen() {
        final StatusLine line = StatusLine.of(
                tapped(Outcome.WAIT, 1).answerUntil(NOW + 4 * MINUTE).build());
        assertEquals(State.WAIT, line.getState());
        assertEquals(NOW + 4 * MINUTE, line.getTime());
        assertEquals(NOW + 4 * MINUTE, line.getExpires());

        assertEquals(State.UPDATED, state(tapped(Outcome.WAIT, 5).answerUntil(NOW)));
    }

    @Test
    public void noInternetIsNotSaidForever() {
        assertEquals(State.NO_INTERNET, state(tapped(Outcome.NO_INTERNET, 9)));
        assertEquals(State.UPDATED, state(tapped(Outcome.NO_INTERNET, 10)));
        assertEquals(State.NO_ANISETTE, state(tapped(Outcome.NO_ANISETTE, 9)));
        assertEquals(State.UPDATED, state(tapped(Outcome.NO_ANISETTE, 10)));
        assertEquals(State.OPEN_THE_APP, state(tapped(Outcome.NEEDS_THE_APP, 9)));
    }

    @Test
    public void anUpdateAfterTheTapMakesItsAnswerOldNews() {
        assertEquals(State.UPDATED,
                state(tapped(Outcome.NO_INTERNET, 5).lastUpdated(NOW - MINUTE)));
    }

    @Test
    public void aSuccessfulTapShowsTheNewTime() {
        final StatusLine line = StatusLine.of(
                tapped(Outcome.UPDATED, 0).lastUpdated(NOW).build());
        assertEquals(State.UPDATED, line.getState());
        assertEquals(NOW, line.getTime());
    }

    @Test
    public void aPauseIsShownOnEveryWidgetUntilTheAppHasUpdated() {
        final Facts.FactsBuilder paused = fine()
                .pausedSince(NOW - 10 * MINUTE).pausedUntil(NOW + 50 * MINUTE);
        assertEquals(State.PAUSED, state(paused));
        assertEquals(NOW + 50 * MINUTE, StatusLine.of(paused.build()).getTime());

        assertEquals("the app has fetched since, so the positions are newer than the pause",
                State.UPDATED, state(paused.lastUpdated(NOW - MINUTE)));
        assertEquals("a tap is still told why nothing happens", State.PAUSED,
                state(paused.answer(Outcome.PAUSED).answeredAt(NOW)
                        .answerUntil(NOW + 50 * MINUTE)));
    }

    @Test
    public void whatIsMissingFromThePicture() {
        assertEquals(State.NO_POSITIONS, state(fine().hasPositions(false).mapIncomplete(true)));
        assertEquals(State.MAP_NOT_LOADED, state(fine().mapIncomplete(true)));
        assertEquals(State.NEVER_UPDATED, state(fine().lastUpdated(0)));
    }

    @Test
    public void theHintAboutTheMapDoesNotHideTheTime() {
        assertEquals(NOW - 20 * MINUTE,
                StatusLine.of(fine().mapIncomplete(true).build()).getTime());
    }

    @Test
    public void tagsNobodyAsksAppleAboutAreForTheApp() {
        assertEquals(State.OPEN_THE_APP, state(fine().canBeUpdated(false).lastUpdated(0)));
    }
}
