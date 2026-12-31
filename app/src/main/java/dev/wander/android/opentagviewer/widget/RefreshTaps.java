package dev.wander.android.opentagviewer.widget;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * The refreshes somebody is waiting for.
 *
 * <p><b>None is waited for longer than {@link #LONGEST_MS}.</b> Android can accept a job and not
 * start it, for hours, when the user or the phone's maker restricts the app. "Updating" would stay
 * up for all of that and the button would seem dead. After this long the widget says what it knows
 * again, a new tap starts over, and the old one is dropped when its job does start: nobody is
 * standing there any more.
 *
 * <p>All times are since boot, which no change of the clock touches.
 */
final class RefreshTaps {
    static final long LONGEST_MS = TimeUnit.MINUTES.toMillis(3);

    /** What a tap means while there may be a refresh already. */
    enum Tap { START, ALREADY_ON_ITS_WAY, ANOTHER_WIDGET_IS_FIRST }

    /** When each widget's refresh was tapped. Only in memory, so a dead process waits for nothing. */
    private final Map<Integer, Long> since = new ConcurrentHashMap<>();

    void started(final int widgetId, final long at) {
        this.since.put(widgetId, at);
    }

    /** @param at which tap: a newer one on the same widget goes on */
    void ended(final int widgetId, final long at) {
        this.since.remove(widgetId, at);
    }

    /** How much longer the widget says "Updating", or 0 when it does not. */
    long updatingFor(final int widgetId, final long now) {
        final Long at = this.since.get(widgetId);
        return at == null || isTooOld(at, now) ? 0L : LONGEST_MS - (now - at);
    }

    static boolean isTooOld(final long at, final long now) {
        return now - at >= LONGEST_MS;
    }

    /**
     * @param pendingWidget whose refresh Android has, waiting or running, or null
     * @param pendingSince  when that was tapped
     */
    static Tap judge(final int widgetId, @Nullable final Integer pendingWidget,
                     final long pendingSince, final long now) {
        if (pendingWidget == null || isTooOld(pendingSince, now)) {
            return Tap.START;
        }
        return pendingWidget == widgetId ? Tap.ALREADY_ON_ITS_WAY : Tap.ANOTHER_WIDGET_IS_FIRST;
    }
}
