package dev.wander.android.opentagviewer.python;

import androidx.annotation.Nullable;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * What a fetch under a request cap came to: the widget's, see {@code report_limits.py}.
 *
 * <p>Unlike {@link FetchResult} alone it says why there is no answer and what was really sent,
 * because the widget waits differently after each kind of failure and pays for every request.
 */
@Getter
@AllArgsConstructor
public class LimitedFetch {

    public enum Reason {
        /** Apple refused the session, or it wants a code. Nothing was tried to repair it. */
        NEEDS_SIGN_IN,
        /** Apple answered with something other than reports: 429, 5xx, an empty body. */
        APPLE_DECLINED,
        /** Apple could not be reached. */
        NETWORK,
        /** The Anisette server could not be reached, so Apple was not asked. */
        NO_ANISETTE,
        /** Searched as far as the cap allows and found nothing. Not a failure. */
        REQUEST_LIMIT,
        /** The account would present a machine other than the one that signed it in. */
        WRONG_MACHINE,
        UNKNOWN;

        /** The Python constant is the same word in lower case. Null means it worked. */
        @Nullable
        static Reason of(@Nullable final String fromPython) {
            if (fromPython == null) {
                return null;
            }
            for (final Reason reason : values()) {
                if (reason.name().equalsIgnoreCase(fromPython)) {
                    return reason;
                }
            }
            return UNKNOWN;
        }
    }

    /** Null when it worked. */
    @Nullable
    private final Reason reason;
    private final int requestsSent;
    /** Can be there beside a reason, when part of a range arrived before the failure. */
    @Nullable
    private final FetchResult result;

    /** Whether Apple said how things stand with this tag, if only that it has nothing. */
    public boolean isAnswered() {
        return this.requestsSent > 0
                && (this.reason == null || this.reason == Reason.REQUEST_LIMIT);
    }
}
