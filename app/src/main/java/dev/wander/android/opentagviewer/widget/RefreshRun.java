package dev.wander.android.opentagviewer.widget;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.concurrent.Callable;

import dev.wander.android.opentagviewer.python.LimitedFetch;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Ending;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Refusal;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Run;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Trigger;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Verdict;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * One refresh: who is asked, in what order, and when to stop.
 *
 * <p><b>It stops at the first failure.</b> Whatever made Apple refuse one tag is the same for the
 * next, and asking again is the traffic this must not cause. Only the end of a run that went
 * through counts as a success, so a run that always fails at its second tag still waits longer
 * every time. The one exception is a tag that fails before anything is sent: that is this phone's
 * trouble with that tag, and it is passed over.
 *
 * <p>It never signs in, signs out, asks for a code or touches the iCloud account.
 *
 * <p>No Android types, so the order of all this is tested on the JVM with a fake Apple that counts:
 * {@code RefreshRunTest}.
 */
final class RefreshRun {
    private static final String TAG = RefreshRun.class.getSimpleName();

    /** What to tell the user, and nothing about how it came to be. */
    enum Outcome {
        UPDATED,
        /** The app fetched moments ago, is fetching, or is open. Nothing to report. */
        LEFT_TO_THE_APP,
        /** Android ended the job, or the results could not be stored. */
        STOPPED,
        SIGNED_OUT,
        /** Somebody is signed in, and Apple does not accept it any more. */
        SESSION_ENDED,
        /** Only the app can go on: another machine, or tags that need a long search. */
        NEEDS_THE_APP,
        NO_INTERNET,
        /** The server that vouches for this phone did not answer, so Apple was not asked. */
        NO_ANISETTE,
        /** Not yet. See {@link Result#getUntil()}. */
        WAIT,
        PAUSED
    }

    @Getter
    @AllArgsConstructor
    static final class Result {
        private final Outcome outcome;
        /** On the phone's clock; 0 when there is no such moment. */
        private final long until;
    }

    /** Whether the stored sign-in can be used. */
    enum Session { READY, SIGNED_OUT, WRONG_MACHINE, FAILED }

    /** Everything around the run that can change while it is running. */
    interface Phone {
        /** Identifies the stored sign-in; null when signed out. */
        @Nullable
        String login();

        boolean isOnline();

        boolean isMapOpen();

        /** The map's own rule for "too soon", shared with it. */
        boolean wasFetchedMomentsAgo();

        void markFetched(long startedAt);

        boolean isStopped();

        long now();

        /** Do this unless a fetch is going on, in which case do nothing and return null. */
        @Nullable
        <T> T ifNobodyIsFetching(Callable<T> work) throws Exception;
    }

    interface Tags {
        /** Those worth asking about, in order. Tags that need a long search are not among them. */
        List<TagToAsk> toAsk() throws Exception;

        /**
         * Keep one tag's answer, and that it was asked about even when there is none. Returns only
         * once it is stored.
         */
        void store(TagToAsk tag, LimitedFetch answer) throws Exception;
    }

    interface Apple {
        /** Restore the session if need be. Asks Apple for nothing, and registers no machine. */
        Session open(String login) throws Exception;

        /** Null when nobody is signed in any more. */
        @Nullable
        LimitedFetch ask(TagToAsk tag, int maxRequests) throws Exception;
    }

    private final AppleRequestGate gate;
    private final Trigger trigger;
    private final Phone phone;
    private final Tags tags;
    private final Apple apple;

    private Run run;
    private String login;

    RefreshRun(@NonNull final AppleRequestGate gate, @NonNull final Trigger trigger,
               @NonNull final Phone phone, @NonNull final Tags tags, @NonNull final Apple apple) {
        this.gate = gate;
        this.trigger = trigger;
        this.phone = phone;
        this.tags = tags;
        this.apple = apple;
    }

    Result run() {
        try {
            return this.goThrough();
        } catch (final Throwable e) {
            // Before or between requests; a failed request is not an exception by then. Errors as
            // well: the widget still has to say something afterwards.
            Log.e(TAG, "The widget's refresh failed", e);
            return result(Outcome.STOPPED);
        }
    }

    private Result goThrough() throws Exception {
        final long startedAt = this.phone.now();
        this.login = this.phone.login();
        if (this.login == null) {
            return result(Outcome.SIGNED_OUT);
        }

        // Asked now to answer a tap at once, and again when the run begins.
        final Verdict verdict = this.gate.check(this.trigger, this.login);
        if (!verdict.isAllowed()) {
            return refused(verdict);
        }
        final Result notNow = this.whyNotNow();
        if (notNow != null) {
            return notNow;
        }

        final List<TagToAsk> toAsk = this.tags.toAsk();
        if (toAsk.isEmpty()) {
            return result(Outcome.NEEDS_THE_APP);
        }

        // No use waking the session for a fetch that is going on already.
        if (this.phone.ifNobodyIsFetching(() -> Boolean.TRUE) == null) {
            return result(Outcome.LEFT_TO_THE_APP);
        }

        // From here on it counts as a run, though nothing was asked yet. Opening the session can
        // download Apple's libraries again, and must not be repeated with every tap either.
        this.run = this.gate.begin(this.trigger, this.login);
        if (!this.run.getVerdict().isAllowed()) {
            return refused(this.run.getVerdict());
        }
        switch (this.apple.open(this.login)) {
            case READY:
                break;
            case SIGNED_OUT:
                return result(Outcome.SIGNED_OUT);
            default:
                return result(Outcome.NEEDS_THE_APP);
        }

        int answered = 0;
        for (final TagToAsk tag : toAsk) {
            final Step step = this.phone.ifNobodyIsFetching(() -> this.askAbout(tag));
            if (step == null) {
                return result(Outcome.LEFT_TO_THE_APP);
            }
            if (step.answer != null) {
                // Before the next request, so a process that dies loses at most one answer.
                this.tags.store(tag, step.answer);
                answered += step.answer.isAnswered() ? 1 : 0;
            }
            if (step.end != null) {
                return step.end;
            }
            if (step.isOutOfRequests) {
                break;
            }
        }
        if (answered == 0) {
            // Nothing could be paid for or sent, so nothing was learned.
            return result(Outcome.NEEDS_THE_APP);
        }

        this.run.end(Ending.SUCCESS);
        this.phone.markFetched(startedAt);
        return result(Outcome.UPDATED);
    }

    /** One tag, with nobody else fetching. */
    private Step askAbout(final TagToAsk tag) {
        final Result notNow = this.whyNotNow();
        if (notNow != null) {
            return Step.end(notNow, null);
        }
        final int allowed = this.run.reserve();
        if (allowed == 0) {
            return Step.outOfRequests();
        }

        final LimitedFetch answer;
        try {
            answer = this.apple.ask(tag, allowed);
        } catch (final Throwable e) {
            // How many went out is unknown, so all that were paid for did.
            Log.e(TAG, "Asking Apple failed in a way nobody expected", e);
            return this.declined(null);
        }
        if (answer == null) {
            this.run.sent(0);
            return Step.end(result(Outcome.SIGNED_OUT), null);
        }
        this.run.sent(answer.getRequestsSent());
        return this.judge(answer);
    }

    private Step judge(final LimitedFetch answer) {
        if (answer.getReason() == null) {
            return Step.next(answer);
        }
        Log.i(TAG, "Apple's answer to the widget: " + answer.getReason());
        switch (answer.getReason()) {
            case REQUEST_LIMIT:
                // This tag has been silent for days. That is not a reason to skip the others.
                return Step.next(answer);
            case NETWORK:
                return Step.end(result(Outcome.NO_INTERNET), answer);
            case NO_ANISETTE:
                return Step.end(result(Outcome.NO_ANISETTE), answer);
            case WRONG_MACHINE:
                return Step.end(result(Outcome.NEEDS_THE_APP), answer);
            case NEEDS_SIGN_IN:
                this.run.end(Ending.NEEDS_SIGN_IN);
                return Step.end(result(Outcome.SESSION_ENDED), answer);
            case UNKNOWN:
                // Failed on this phone, over this tag, before anything was sent: its stored keys
                // are damaged, say. Apple has not declined anything, and the next tag may be fine.
                return answer.getRequestsSent() == 0 ? Step.next(answer) : this.declined(answer);
            case APPLE_DECLINED:
            default:
                return this.declined(answer);
        }
    }

    private Step declined(@Nullable final LimitedFetch answer) {
        this.run.end(Ending.DECLINED);
        return Step.end(refused(this.gate.check(this.trigger, this.login)), answer);
    }

    /** What has changed since the last look, or null when nothing stands in the way. */
    @Nullable
    private Result whyNotNow() {
        if (this.phone.isStopped()) {
            return result(Outcome.STOPPED);
        }
        if (this.phone.isMapOpen() || this.phone.wasFetchedMomentsAgo()) {
            return result(Outcome.LEFT_TO_THE_APP);
        }
        if (!this.login.equals(this.phone.login())) {
            return result(Outcome.SIGNED_OUT);
        }
        return this.phone.isOnline() ? null : result(Outcome.NO_INTERNET);
    }

    private static Result refused(final Verdict verdict) {
        final Refusal refusal = verdict.getRefusal();
        if (refusal == Refusal.NEEDS_SIGN_IN) {
            return result(Outcome.SESSION_ENDED);
        }
        if (refusal == Refusal.CANNOT_RECORD) {
            return result(Outcome.NEEDS_THE_APP);
        }
        return new Result(
                refusal == Refusal.PAUSED ? Outcome.PAUSED : Outcome.WAIT, verdict.getUntil());
    }

    private static Result result(final Outcome outcome) {
        return new Result(outcome, 0L);
    }

    @AllArgsConstructor
    private static final class Step {
        @Nullable
        private final LimitedFetch answer;
        @Nullable
        private final Result end;
        private final boolean isOutOfRequests;

        private static Step next(final LimitedFetch answer) {
            return new Step(answer, null, false);
        }

        private static Step end(final Result end, @Nullable final LimitedFetch answer) {
            return new Step(answer, end, false);
        }

        private static Step outOfRequests() {
            return new Step(null, null, true);
        }
    }
}
