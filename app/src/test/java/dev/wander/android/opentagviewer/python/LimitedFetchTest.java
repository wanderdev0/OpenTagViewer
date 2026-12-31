package dev.wander.android.opentagviewer.python;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import dev.wander.android.opentagviewer.python.LimitedFetch.Reason;

public class LimitedFetchTest {

    @Test
    public void onlyAnAnswerFromAppleIsOne() {
        assertTrue(new LimitedFetch(null, 1, null).isAnswered());
        assertTrue("searched as far as allowed", new LimitedFetch(Reason.REQUEST_LIMIT, 3, null)
                .isAnswered());
        assertFalse("nothing was asked", new LimitedFetch(null, 0, null).isAnswered());
        for (final Reason reason : Reason.values()) {
            if (reason != Reason.REQUEST_LIMIT) {
                assertFalse(reason.name(), new LimitedFetch(reason, 1, null).isAnswered());
            }
        }
    }

    /** The words are Python's, in report_limits.py. */
    @Test
    public void whatPythonSaysIsUnderstood() {
        assertNull(Reason.of(null));
        assertEquals(Reason.NO_ANISETTE, Reason.of("no_anisette"));
        assertEquals(Reason.NEEDS_SIGN_IN, Reason.of("needs_sign_in"));
        assertEquals(Reason.UNKNOWN, Reason.of("a word from another version"));
    }
}
