package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import dev.wander.android.opentagviewer.widget.AppleRequestGate.Ending;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Refusal;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Run;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Trigger;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Verdict;

/**
 * What keeps a widget from asking Apple too much (AGENTS.md rule 26).
 *
 * <p>Every test makes a new gate for every question, which is what a process that was killed and
 * started again would see.
 */
public class AppleRequestGateTest {
    private static final long MINUTE = FakeGate.MINUTE;
    private static final long HOUR = FakeGate.HOUR;
    private static final String LOGIN = "login";

    private final FakeGate phone = new FakeGate();

    private Verdict manual() {
        return this.phone.gate().check(Trigger.MANUAL, LOGIN);
    }

    private Refusal automatic() {
        return this.phone.gate().check(Trigger.AUTOMATIC, LOGIN).getRefusal();
    }

    /** One run that sent this many requests, a tag for every one, and ended well. */
    private void runOf(final Trigger trigger, final int requests) {
        final Run run = this.phone.gate().begin(trigger, LOGIN);
        assertTrue("a run was refused: " + run.getVerdict().getRefusal(),
                run.getVerdict().isAllowed());
        for (int i = 0; i < requests; i++) {
            assertTrue(run.reserve() > 0);
            run.sent(1);
        }
        run.end(Ending.SUCCESS);
    }

    private void failedRun() {
        final Run run = this.phone.gate().begin(Trigger.MANUAL, LOGIN);
        assertTrue(run.getVerdict().isAllowed());
        run.reserve();
        run.sent(1);
        run.end(Ending.DECLINED);
    }

    // ------------------------------------------------------------------ between runs

    @Test
    public void theFirstRunMayStart() {
        assertTrue(this.manual().isAllowed());
    }

    @Test
    public void theNextRunWaitsFiveMinutesWhoeverAsks() {
        this.runOf(Trigger.AUTOMATIC, 1);

        final Verdict verdict = this.manual();
        assertEquals(Refusal.TOO_SOON, verdict.getRefusal());
        assertEquals(this.phone.wall + 5 * MINUTE, verdict.getUntil());

        this.phone.pass(5 * MINUTE - 1);
        assertEquals(Refusal.TOO_SOON, this.manual().getRefusal());
        this.phone.pass(1);
        assertTrue(this.manual().isAllowed());
    }

    @Test
    public void twoWidgetsAtTheSameMomentGetOneRun() {
        final Run first = this.phone.gate().begin(Trigger.MANUAL, LOGIN);
        final Run second = this.phone.gate().begin(Trigger.MANUAL, LOGIN);

        assertTrue(first.getVerdict().isAllowed());
        assertEquals(Refusal.TOO_SOON, second.getVerdict().getRefusal());
        assertEquals("a refused run was allowed a request", 0, second.reserve());
    }

    @Test
    public void manyThreadsAtTheSameMomentGetOneRun() throws Exception {
        final Thread[] threads = new Thread[16];
        final Run[] runs = new Run[threads.length];
        for (int i = 0; i < threads.length; i++) {
            final int each = i;
            threads[i] = new Thread(() ->
                    runs[each] = this.phone.gate().begin(Trigger.MANUAL, LOGIN));
        }
        for (final Thread thread : threads) {
            thread.start();
        }
        for (final Thread thread : threads) {
            thread.join();
        }

        int allowed = 0;
        for (final Run run : runs) {
            allowed += run.getVerdict().isAllowed() ? 1 : 0;
        }
        assertEquals(1, allowed);
    }

    // ------------------------------------------------------------------ written before it is spent

    @Test
    public void aProcessKilledAfterStartingStillWaits() {
        this.phone.gate().begin(Trigger.MANUAL, LOGIN);

        assertEquals(Refusal.TOO_SOON, this.manual().getRefusal());
    }

    @Test
    public void aProcessKilledDuringARequestHasPaidForAllItCouldHaveSent() {
        // 33 runs that die in the middle of their first tag: 99 requests paid for.
        for (int i = 0; i < 33; i++) {
            assertEquals(AppleRequestGate.MAX_PER_TAG,
                    this.phone.gate().begin(Trigger.MANUAL, LOGIN).reserve());
            this.phone.pass(5 * MINUTE);
        }
        final Run last = this.phone.gate().begin(Trigger.MANUAL, LOGIN);
        assertEquals("only one of the hundred is left", 1, last.reserve());
        assertEquals(0, last.reserve());
    }

    @Test
    public void nothingMayBeSentWhenItCannotBeWrittenDown() {
        final Run run = this.phone.gate().begin(Trigger.MANUAL, LOGIN);
        this.phone.diskIsFull = true;
        assertEquals(0, run.reserve());

        final FakeGate full = new FakeGate();
        full.diskIsFull = true;
        final Run other = full.gate().begin(Trigger.MANUAL, LOGIN);
        assertEquals(Refusal.CANNOT_RECORD, other.getVerdict().getRefusal());
        assertEquals(0, other.reserve());
    }

    @Test
    public void anUnreadableRecordCountsAsAFullDay() {
        this.phone.record = "{\"at\":";

        assertFalse(this.manual().isAllowed());
        this.phone.pass(23 * HOUR);
        assertEquals(Refusal.DAILY_LIMIT, this.manual().getRefusal());
        this.phone.pass(HOUR);
        assertTrue(this.manual().isAllowed());
    }

    // ------------------------------------------------------------------ how much

    @Test
    public void aRunSendsAtMostTwenty() {
        final Run run = this.phone.gate().begin(Trigger.MANUAL, LOGIN);
        int sent = 0;
        for (int allowed = run.reserve(); allowed > 0; allowed = run.reserve()) {
            assertTrue(allowed <= AppleRequestGate.MAX_PER_TAG);
            run.sent(allowed);
            sent += allowed;
        }
        assertEquals(20, sent);
    }

    @Test
    public void aRunOfOneRequestTagsReachesTwentyOfThem() {
        this.runOf(Trigger.MANUAL, 20);
    }

    @Test
    public void whatWasNotSentIsGivenBack() {
        final Run run = this.phone.gate().begin(Trigger.MANUAL, LOGIN);
        for (int i = 0; i < 200; i++) {
            assertEquals(3, run.reserve());
            run.sent(0);
        }
    }

    @Test
    public void aDayHoldsAHundredAndAutomaticRunsLeaveThirtyOfThem() {
        for (int i = 0; i < 3; i++) {
            this.runOf(Trigger.AUTOMATIC, 20);
            this.phone.pass(HOUR);
        }
        final Run last = this.phone.gate().begin(Trigger.AUTOMATIC, LOGIN);
        int sent = 0;
        while (last.reserve() > 0) {
            last.sent(1);
            sent++;
        }
        assertEquals("automatic runs stop at seventy", 10, sent);
        this.phone.pass(HOUR);
        assertEquals(Refusal.DAILY_LIMIT, this.automatic());

        this.runOf(Trigger.MANUAL, 20);
        this.phone.pass(5 * MINUTE);
        this.runOf(Trigger.MANUAL, 10);
        this.phone.pass(5 * MINUTE);
        assertEquals("and the button at a hundred",
                Refusal.DAILY_LIMIT, this.manual().getRefusal());
    }

    @Test
    public void theDayIsARollingOneAndTheTimeGivenIsRight() {
        for (int i = 0; i < 5; i++) {
            this.runOf(Trigger.MANUAL, 20);
            this.phone.pass(HOUR);
        }
        final Verdict verdict = this.manual();
        assertEquals(Refusal.DAILY_LIMIT, verdict.getRefusal());
        assertEquals("when the first of the five is a day old",
                this.phone.wall + 19 * HOUR, verdict.getUntil());

        this.phone.pass(19 * HOUR);
        this.runOf(Trigger.MANUAL, 20);
        this.phone.pass(5 * MINUTE);
        assertEquals(Refusal.DAILY_LIMIT, this.manual().getRefusal());
    }

    // ------------------------------------------------------------------ after a failure

    @Test
    public void afterApplesNoTheWaitsGrowAndASuccessEndsThem() {
        for (final long hours : new long[]{1, 4, 24, 24}) {
            this.failedRun();
            final Verdict verdict = this.manual();
            assertEquals(Refusal.PAUSED, verdict.getRefusal());
            assertEquals(this.phone.wall + hours * HOUR, verdict.getUntil());
            assertEquals(this.phone.wall, this.phone.gate().pausedSince());
            assertEquals("the automatic refresh waits too", Refusal.PAUSED, this.automatic());

            this.phone.pass(hours * HOUR - 1);
            assertEquals(Refusal.PAUSED, this.manual().getRefusal());
            this.phone.pass(1);
        }
        assertEquals(0L, this.phone.gate().pausedSince());

        this.runOf(Trigger.MANUAL, 1);
        this.phone.pass(5 * MINUTE);
        this.failedRun();
        assertEquals("it starts from the beginning",
                this.phone.wall + HOUR, this.manual().getUntil());
    }

    @Test
    public void theAppsOwnSuccessDoesNotShortenAWait() {
        this.failedRun();
        this.phone.gate().theAppFetchedSuccessfully();

        assertEquals(Refusal.PAUSED, this.manual().getRefusal());
    }

    @Test
    public void aRunThatLearnedNothingChangesNothing() {
        this.failedRun();
        this.phone.pass(HOUR);
        final Run offline = this.phone.gate().begin(Trigger.MANUAL, LOGIN);
        offline.reserve();
        offline.sent(1);
        offline.end(Ending.NOTHING_LEARNED);
        this.phone.pass(5 * MINUTE);

        this.failedRun();
        assertEquals("still the second wait", this.phone.wall + 4 * HOUR, this.manual().getUntil());
    }

    @Test
    public void aRefusedSessionIsNotTriedAgainHoweverLong() {
        this.phone.gate().begin(Trigger.MANUAL, LOGIN).end(Ending.NEEDS_SIGN_IN);

        this.phone.pass(30 * 24 * HOUR);
        this.phone.restart(HOUR);
        assertEquals(Refusal.NEEDS_SIGN_IN, this.manual().getRefusal());
        assertEquals(Refusal.NEEDS_SIGN_IN, this.automatic());
        assertEquals("there is no time to wait for", 0L, this.manual().getUntil());
    }

    @Test
    public void theAppsOwnSuccessEndsThat() {
        this.phone.gate().begin(Trigger.MANUAL, LOGIN).end(Ending.NEEDS_SIGN_IN);
        this.phone.pass(HOUR);

        this.phone.gate().theAppFetchedSuccessfully();
        assertTrue(this.manual().isAllowed());
    }

    @Test
    public void soDoesSigningInAgain() {
        this.phone.gate().begin(Trigger.MANUAL, LOGIN).end(Ending.NEEDS_SIGN_IN);
        this.phone.pass(HOUR);

        assertNull(this.phone.gate().check(Trigger.MANUAL, "another login").getRefusal());
        assertEquals(Refusal.NEEDS_SIGN_IN, this.manual().getRefusal());
    }

    // ------------------------------------------------------------------ the phone's clock

    @Test
    public void puttingTheClockBackOpensNothing() {
        this.runOf(Trigger.MANUAL, 20);
        this.phone.wall -= 48 * HOUR;

        assertEquals(Refusal.TOO_SOON, this.manual().getRefusal());
        assertEquals(this.phone.wall + 5 * MINUTE, this.manual().getUntil());
    }

    @Test
    public void norDoesItKeepAnythingShutForLonger() {
        this.runOf(Trigger.MANUAL, 1);
        this.phone.wall -= 48 * HOUR;

        this.phone.pass(5 * MINUTE);
        assertTrue(this.manual().isAllowed());

        this.failedRun();
        this.phone.wall -= 48 * HOUR;
        this.phone.pass(HOUR);
        assertTrue(this.manual().isAllowed());
    }

    @Test
    public void puttingTheClockForwardOpensNothingEither() {
        for (int i = 0; i < 5; i++) {
            this.runOf(Trigger.MANUAL, 20);
            this.phone.pass(5 * MINUTE);
        }
        this.phone.wall += 48 * HOUR;

        assertEquals(Refusal.DAILY_LIMIT, this.manual().getRefusal());
    }

    @Test
    public void aRestartKeepsTheRecordAndCountsTheTimeInBetween() {
        this.failedRun();
        this.phone.pass(20 * MINUTE);
        this.phone.restart(10 * MINUTE);

        assertEquals(Refusal.PAUSED, this.manual().getRefusal());
        assertEquals(this.phone.wall + 30 * MINUTE, this.manual().getUntil());
        this.phone.pass(30 * MINUTE);
        assertTrue(this.manual().isAllowed());
    }

    @Test
    public void aClockThatWentBackOverARestartHoldsNothingForLongerThanUsual() {
        this.failedRun();
        this.phone.restart(-48 * HOUR);

        assertEquals(Refusal.PAUSED, this.manual().getRefusal());
        this.phone.pass(HOUR - 1);
        assertEquals(Refusal.PAUSED, this.manual().getRefusal());
        this.phone.pass(1);
        assertTrue(this.manual().isAllowed());
    }

    @Test
    public void aPhoneThatCannotCountItsRestartsIsNoticedByItsUptime() {
        this.phone.boot = -1;
        this.failedRun();
        this.phone.restart(2 * HOUR);
        this.phone.boot = -1;

        assertTrue(this.manual().isAllowed());
    }

    @Test
    public void askingChangesNothing() {
        this.runOf(Trigger.MANUAL, 1);
        final int before = this.phone.writes;
        this.manual();
        this.phone.gate().pausedSince();
        this.phone.gate().theAppFetchedSuccessfully();

        assertEquals(before, this.phone.writes);
    }
}
