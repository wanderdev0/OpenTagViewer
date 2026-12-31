package dev.wander.android.opentagviewer.widget;

import androidx.annotation.Nullable;

import dev.wander.android.opentagviewer.widget.RefreshRun.Outcome;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/**
 * The one line that says how current the widget is, or what is in the way.
 *
 * <p>What blocks everything comes first, then the answer to the last tap for a while, then what is
 * missing from the picture, and otherwise the time of the last update.
 */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
final class StatusLine {
    /** How long the answer to a tap is shown when it names no time of its own. */
    static final long ANSWER_SHOWN_MS = 10 * 60_000L;

    enum State {
        NO_TAGS, UPDATING, SIGN_IN, SESSION_ENDED, OPEN_THE_APP, NO_INTERNET, NO_ANISETTE, WAIT,
        PAUSED,
        NO_POSITIONS, MAP_NOT_LOADED, UPDATED, NEVER_UPDATED
    }

    @Builder
    static final class Facts {
        private final long now;
        private final boolean hasTags;
        private final boolean hasPositions;
        private final boolean mapIncomplete;
        /** Until when "Updating" may be said, or 0 when nothing is. */
        private final long updatingUntil;
        /** Apple refused the stored sign-in. */
        private final boolean sessionEnded;
        /** Whether Apple is asked about any of these tags at all. */
        private final boolean canBeUpdated;
        /** See {@link LastUpdate}. 0 if never. */
        private final long lastUpdated;
        /** 0 unless Apple's last answer to a widget was no and that wait still runs. */
        private final long pausedSince;
        private final long pausedUntil;
        /** What the last tap on this widget's refresh button came to. */
        @Nullable
        private final Outcome answer;
        private final long answeredAt;
        private final long answerUntil;
    }

    private final State state;
    /** The time in the text, or 0 if there is none in it. */
    private final long time;
    /** When this line stops being true by itself, or 0 if it does not. */
    private final long expires;

    /** Nobody is signed in. Nothing else about the widget is said then, or shown. */
    static StatusLine signedOut() {
        return of(State.SIGN_IN);
    }

    static StatusLine of(final Facts facts) {
        if (!facts.hasTags) {
            return of(State.NO_TAGS);
        }
        if (facts.updatingUntil > facts.now) {
            return new StatusLine(State.UPDATING, 0L, facts.updatingUntil);
        }
        if (facts.sessionEnded) {
            return of(State.SESSION_ENDED);
        }
        // An update after the answer makes the answer old news, whoever fetched it.
        if (facts.answer != null && facts.answeredAt >= facts.lastUpdated) {
            final StatusLine answer = answerTo(facts);
            if (answer != null && facts.now < answer.expires) {
                return answer;
            }
        }
        if (facts.pausedSince > facts.lastUpdated && facts.now < facts.pausedUntil) {
            return until(State.PAUSED, facts.pausedUntil);
        }
        if (!facts.hasPositions) {
            return of(State.NO_POSITIONS);
        }
        if (facts.mapIncomplete) {
            // With the time of the last update, which is the more important of the two.
            return new StatusLine(State.MAP_NOT_LOADED, facts.lastUpdated, 0L);
        }
        if (!facts.canBeUpdated) {
            return of(State.OPEN_THE_APP);
        }
        return facts.lastUpdated > 0
                ? new StatusLine(State.UPDATED, facts.lastUpdated, 0L) : of(State.NEVER_UPDATED);
    }

    @Nullable
    private static StatusLine answerTo(final Facts facts) {
        final long expires = facts.answeredAt + ANSWER_SHOWN_MS;
        switch (facts.answer) {
            case WAIT:
                return until(State.WAIT, facts.answerUntil);
            case PAUSED:
                return until(State.PAUSED, facts.answerUntil);
            case NO_INTERNET:
                return new StatusLine(State.NO_INTERNET, 0L, expires);
            case NO_ANISETTE:
                return new StatusLine(State.NO_ANISETTE, 0L, expires);
            case NEEDS_THE_APP:
                return new StatusLine(State.OPEN_THE_APP, 0L, expires);
            default:
                return null;
        }
    }

    private static StatusLine of(final State state) {
        return new StatusLine(state, 0L, 0L);
    }

    private static StatusLine until(final State state, final long time) {
        return new StatusLine(state, time, time);
    }
}
