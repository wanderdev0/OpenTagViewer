package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

import dev.wander.android.opentagviewer.python.AccessoryRequest;
import dev.wander.android.opentagviewer.python.FetchResult;
import dev.wander.android.opentagviewer.python.LimitedFetch;
import dev.wander.android.opentagviewer.python.LimitedFetch.Reason;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Refusal;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Trigger;
import dev.wander.android.opentagviewer.widget.RefreshRun.Outcome;
import dev.wander.android.opentagviewer.widget.RefreshRun.Result;
import dev.wander.android.opentagviewer.widget.RefreshRun.Session;

/**
 * A widget's refresh against an Apple that counts, with the real gate.
 *
 * <p>How many requests one tag may cost is not in here but in {@code test_widget_report_limits.py},
 * where they are counted at a server. This is about how many tags are asked for, and when none is.
 */
public class RefreshRunTest {
    private static final long MINUTE = FakeGate.MINUTE;
    private static final long HOUR = FakeGate.HOUR;

    private final FakeGate clock = new FakeGate();
    private final Phone phone = new Phone();
    private final Tags tags = new Tags();
    private final Apple apple = new Apple();

    private final class Phone implements RefreshRun.Phone {
        private String login = "login";
        private boolean online = true;
        private boolean mapOpen;
        private boolean fetchedMomentsAgo;
        private boolean stopped;
        private boolean busy;
        private int marked;

        @Override
        public String login() {
            return this.login;
        }

        @Override
        public boolean isOnline() {
            return this.online;
        }

        @Override
        public boolean isMapOpen() {
            return this.mapOpen;
        }

        @Override
        public boolean wasFetchedMomentsAgo() {
            return this.fetchedMomentsAgo;
        }

        @Override
        public void markFetched(final long startedAt) {
            this.marked++;
        }

        @Override
        public boolean isStopped() {
            return this.stopped;
        }

        @Override
        public long now() {
            return RefreshRunTest.this.clock.wall;
        }

        @Override
        public <T> T ifNobodyIsFetching(final Callable<T> work) throws Exception {
            return this.busy ? null : work.call();
        }
    }

    private static final class Tags implements RefreshRun.Tags {
        private int count = 4;
        /** "asked" and "stored", in the order they happened. */
        private final List<String> log = new ArrayList<>();
        private boolean storingFails;

        @Override
        public List<TagToAsk> toAsk() {
            final List<TagToAsk> tags = new ArrayList<>();
            for (int i = 0; i < this.count; i++) {
                tags.add(new TagToAsk(new AccessoryRequest("tag-" + i, "{}"), null, false));
            }
            return tags;
        }

        @Override
        public void store(final TagToAsk tag, final LimitedFetch answer) {
            if (this.storingFails) {
                throw new IllegalStateException("the disk is full");
            }
            this.log.add("stored " + tag.getRequest().getBeaconId());
        }
    }

    private final class Apple implements RefreshRun.Apple {
        private Session session = Session.READY;
        private int opened;
        private int asked;
        private int requests;
        private Reason answer;
        /** The tag from which on {@link #answer} is given. Those before are fine. */
        private int failsFrom;
        /** And up to which. */
        private int failsUntil = Integer.MAX_VALUE;
        private int sentWhenItFails = 1;
        private Runnable opening = () -> { };
        private Runnable whileAsking = () -> { };
        private RuntimeException throwing;

        @Override
        public Session open(final String login) {
            this.opened++;
            this.opening.run();
            return this.session;
        }

        @Override
        public LimitedFetch ask(final TagToAsk tag, final int maxRequests) {
            assertTrue(maxRequests >= 1 && maxRequests <= 3);
            final Reason reason = this.asked >= this.failsFrom && this.asked < this.failsUntil
                    ? this.answer : null;
            this.asked++;
            final int sent = reason == null ? 1 : this.sentWhenItFails;
            this.requests += sent;
            RefreshRunTest.this.tags.log.add("asked " + tag.getRequest().getBeaconId());
            this.whileAsking.run();
            if (this.throwing != null) {
                throw this.throwing;
            }
            return new LimitedFetch(reason, sent, reason != null ? null
                    : new FetchResult(Map.of(), Map.of(), Set.of(), Set.of()));
        }
    }

    private Result run(final Trigger trigger) {
        return new RefreshRun(this.clock.gate(), trigger, this.phone, this.tags, this.apple).run();
    }

    private Outcome tap() {
        return this.run(Trigger.MANUAL).getOutcome();
    }

    private void assertNothingWasSent() {
        assertEquals("requests", 0, this.apple.requests);
    }

    // ------------------------------------------------------------------ when it goes well

    @Test
    public void everyTagIsAskedForOnceAndStoredBeforeTheNext() {
        this.tags.count = 2;

        assertEquals(Outcome.UPDATED, this.tap());
        assertEquals(List.of("asked tag-0", "stored tag-0", "asked tag-1", "stored tag-1"),
                this.tags.log);
        assertEquals("the map hears of it", 1, this.phone.marked);
    }

    @Test
    public void aSecondTapSendsNothing() {
        this.tap();
        final Result second = this.run(Trigger.MANUAL);

        assertEquals(Outcome.WAIT, second.getOutcome());
        assertEquals(this.clock.wall + 5 * MINUTE, second.getUntil());
        assertEquals(4, this.apple.requests);
    }

    @Test
    public void moreTagsThanFitStopAtTwenty() {
        this.tags.count = 50;

        assertEquals(Outcome.UPDATED, this.tap());
        assertEquals(20, this.apple.requests);
    }

    @Test
    public void aSilentTagDoesNotStopTheOthers() {
        this.apple.answer = Reason.REQUEST_LIMIT;

        assertEquals(Outcome.UPDATED, this.tap());
        assertEquals(4, this.apple.asked);
        assertEquals("that it was asked about is remembered", 8, this.tags.log.size());
    }

    // ------------------------------------------------------------------ when Apple says no

    private void assertStopsAtTheFirst(final Reason reason, final Outcome outcome) {
        this.apple.answer = reason;
        assertEquals(outcome, this.tap());
        assertEquals("tags asked about after " + reason, 1, this.apple.asked);
        assertEquals("a failed run counts as fetched", 0, this.phone.marked);
    }

    @Test
    public void aRefusedSessionStopsTheRunAndEveryRunAfterIt() {
        this.assertStopsAtTheFirst(Reason.NEEDS_SIGN_IN, Outcome.SESSION_ENDED);

        for (int day = 0; day < 7; day++) {
            this.clock.pass(24 * HOUR);
            assertEquals(Outcome.SESSION_ENDED, this.tap());
            assertEquals(Outcome.SESSION_ENDED, this.run(Trigger.AUTOMATIC).getOutcome());
        }
        assertEquals("requests in a week of trying", 1, this.apple.requests);

        this.apple.answer = null;
        this.clock.gate().theAppFetchedSuccessfully();
        assertEquals(Outcome.UPDATED, this.tap());
    }

    @Test
    public void aRefusalStopsTheRunAndTheNextWaits() {
        this.assertStopsAtTheFirst(Reason.APPLE_DECLINED, Outcome.PAUSED);

        this.clock.pass(HOUR - 1);
        final Result early = this.run(Trigger.MANUAL);
        assertEquals(Outcome.PAUSED, early.getOutcome());
        assertEquals(this.clock.wall + 1, early.getUntil());
        assertEquals(1, this.apple.requests);
    }

    @Test
    public void anAnswerNobodyUnderstandsIsTreatedTheSame() {
        this.assertStopsAtTheFirst(Reason.UNKNOWN, Outcome.PAUSED);
    }

    @Test
    public void soIsACallThatThrows() {
        this.apple.throwing = new IllegalStateException("the bridge fell down");

        assertEquals(Outcome.PAUSED, this.tap());
        assertEquals(1, this.apple.asked);
    }

    @Test
    public void aRunThatAlwaysFailsLaterStillWaitsLongerEachTime() {
        this.apple.answer = Reason.APPLE_DECLINED;
        this.apple.failsFrom = 1;
        assertEquals(this.clock.wall + HOUR, this.run(Trigger.MANUAL).getUntil());

        this.clock.pass(HOUR);
        this.apple.asked = 0;
        assertEquals(this.clock.wall + 4 * HOUR, this.run(Trigger.MANUAL).getUntil());
    }

    @Test
    public void noNetworkStopsTheRunAndIsNotHeldAgainstAnybody() {
        this.assertStopsAtTheFirst(Reason.NETWORK, Outcome.NO_INTERNET);

        this.clock.pass(5 * MINUTE);
        this.apple.answer = null;
        assertEquals(Outcome.UPDATED, this.tap());
    }

    @Test
    public void anotherMachineStopsTheRun() {
        this.assertStopsAtTheFirst(Reason.WRONG_MACHINE, Outcome.NEEDS_THE_APP);
    }

    @Test
    public void anAnisetteServerThatIsDownIsNotCalledAMissingNetwork() {
        this.apple.sentWhenItFails = 0;
        this.assertStopsAtTheFirst(Reason.NO_ANISETTE, Outcome.NO_ANISETTE);

        this.clock.pass(5 * MINUTE);
        assertTrue("Apple was not asked, so there is nothing to wait for",
                this.clock.gate().check(Trigger.MANUAL, "login").isAllowed());
    }

    @Test
    public void aTagThatFailsOnThisPhoneIsPassedOverAndTheOthersGoOn() {
        this.apple.answer = Reason.UNKNOWN;
        this.apple.sentWhenItFails = 0;
        this.apple.failsUntil = 1;

        for (int tap = 0; tap < 10; tap++) {
            this.apple.asked = 0;
            assertEquals(Outcome.UPDATED, this.tap());
            assertEquals("tags asked about", 4, this.apple.asked);
            this.clock.pass(5 * MINUTE);
        }
        assertEquals("the damaged one cost nothing", 30, this.apple.requests);
        assertTrue("that it was tried is remembered, so it is not first in line forever",
                this.tags.log.contains("stored tag-0"));
    }

    @Test
    public void whenEveryTagFailsHereNothingWasUpdated() {
        this.apple.answer = Reason.UNKNOWN;
        this.apple.sentWhenItFails = 0;

        assertEquals(Outcome.NEEDS_THE_APP, this.tap());
        assertEquals(0, this.phone.marked);
    }

    @Test
    public void anErrorIsNotTheEndOfTheThread() {
        this.apple.opening = () -> {
            throw new NoClassDefFoundError("java/time/Instant");
        };
        assertEquals(Outcome.STOPPED, this.tap());
    }

    // ------------------------------------------------------------------ when it must not start

    @Test
    public void signedOut() {
        this.phone.login = null;
        assertEquals(Outcome.SIGNED_OUT, this.tap());
        this.assertNothingWasSent();
        assertEquals("the session was touched", 0, this.apple.opened);
    }

    @Test
    public void offline() {
        this.phone.online = false;
        assertEquals(Outcome.NO_INTERNET, this.tap());
        this.assertNothingWasSent();

        this.phone.online = true;
        assertEquals("and no five minutes to wait for it", Outcome.UPDATED, this.tap());
    }

    @Test
    public void theMapIsOpen() {
        this.phone.mapOpen = true;
        assertEquals(Outcome.LEFT_TO_THE_APP, this.tap());
        this.assertNothingWasSent();
    }

    @Test
    public void theMapFetchedMomentsAgo() {
        this.phone.fetchedMomentsAgo = true;
        assertEquals(Outcome.LEFT_TO_THE_APP, this.tap());
        this.assertNothingWasSent();
    }

    @Test
    public void theAppIsFetching() {
        this.phone.busy = true;
        assertEquals(Outcome.LEFT_TO_THE_APP, this.tap());
        this.assertNothingWasSent();
        assertEquals("the session was opened for nothing", 0, this.apple.opened);
        assertTrue("and no five minutes to wait for that",
                this.clock.gate().check(Trigger.MANUAL, "login").isAllowed());
    }

    @Test
    public void noTagIsCheapEnoughToAskAbout() {
        this.tags.count = 0;
        assertEquals(Outcome.NEEDS_THE_APP, this.tap());
        this.assertNothingWasSent();
        assertEquals(0, this.apple.opened);
    }

    @Test
    public void theSessionBelongsToAnotherMachine() {
        this.apple.session = Session.WRONG_MACHINE;
        assertEquals(Outcome.NEEDS_THE_APP, this.tap());
        this.assertNothingWasSent();
    }

    /** Opening it can download Apple's libraries, so it is not free although no report is asked. */
    @Test
    public void tenTapsOpenTheSessionOnce() {
        this.apple.session = Session.WRONG_MACHINE;
        for (int tap = 0; tap < 10; tap++) {
            this.tap();
            this.clock.pass(10_000);
        }
        assertEquals(1, this.apple.opened);
    }

    @Test
    public void theRunIsWrittenDownBeforeTheSessionIsOpened() {
        this.apple.opening = () -> assertEquals(Refusal.TOO_SOON,
                this.clock.gate().check(Trigger.MANUAL, "login").getRefusal());

        assertEquals(Outcome.UPDATED, this.tap());
    }

    @Test
    public void theSignInWasRemovedWhileItWasBeingRestored() {
        this.apple.session = Session.SIGNED_OUT;
        assertEquals(Outcome.SIGNED_OUT, this.tap());
        this.assertNothingWasSent();
    }

    @Test
    public void whatWasSpentCannotBeWrittenDown() {
        this.clock.gate().begin(Trigger.MANUAL, "login");
        this.clock.pass(HOUR);
        this.clock.diskIsFull = true;
        assertEquals(Outcome.NEEDS_THE_APP, this.tap());
        this.assertNothingWasSent();
        assertEquals("nothing sent is not a success", 0, this.phone.marked);
    }

    // ------------------------------------------------------------------ when things change on the way

    private void assertStopsAfterOneWhen(final Runnable change, final Outcome outcome) {
        this.apple.whileAsking = change;
        assertEquals(outcome, this.tap());
        assertEquals(1, this.apple.requests);
        assertEquals("the answer that did come was thrown away",
                List.of("asked tag-0", "stored tag-0"), this.tags.log);
    }

    @Test
    public void theMapIsOpenedDuringARun() {
        this.assertStopsAfterOneWhen(() -> this.phone.mapOpen = true, Outcome.LEFT_TO_THE_APP);
    }

    @Test
    public void somebodySignsOutDuringARun() {
        this.assertStopsAfterOneWhen(() -> this.phone.login = null, Outcome.SIGNED_OUT);
    }

    @Test
    public void somebodyElseSignsInDuringARun() {
        this.assertStopsAfterOneWhen(() -> this.phone.login = "other", Outcome.SIGNED_OUT);
    }

    @Test
    public void androidEndsTheJobDuringARun() {
        this.assertStopsAfterOneWhen(() -> this.phone.stopped = true, Outcome.STOPPED);
    }

    @Test
    public void theAppStartsFetchingDuringARun() {
        this.assertStopsAfterOneWhen(() -> this.phone.busy = true, Outcome.LEFT_TO_THE_APP);
    }

    @Test
    public void whatCannotBeStoredIsNotFollowedByMore() {
        this.tags.storingFails = true;
        assertEquals(Outcome.STOPPED, this.tap());
        assertEquals(1, this.apple.requests);
    }

    // ------------------------------------------------------------------ the two budgets

    @Test
    public void anAutomaticRefreshCannotUseUpTheButton() {
        this.tags.count = 20;
        int runs = 0;
        while (this.run(Trigger.AUTOMATIC).getOutcome() == Outcome.UPDATED) {
            this.clock.pass(HOUR);
            runs++;
            assertTrue("it never stops", runs < 24);
        }
        assertEquals(70, this.apple.requests);
        assertEquals(Refusal.DAILY_LIMIT,
                this.clock.gate().check(Trigger.AUTOMATIC, "login").getRefusal());

        assertEquals(Outcome.UPDATED, this.tap());
        assertEquals(90, this.apple.requests);
    }
}
