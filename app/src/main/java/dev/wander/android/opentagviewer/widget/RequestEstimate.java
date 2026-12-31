package dev.wander.android.opentagviewer.widget;

import java.util.Collection;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** What an automatic refresh asks of Apple in a day, for the settings screen to say. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class RequestEstimate {

    /**
     * For all of these widgets together, because one job does it for them all: each tag as often as
     * the most frequent widget that shows it, and one request each time, as measured for a tag heard
     * within the last three days.
     */
    static int perDay(final Collection<String> tags, final Collection<MapWidgetSettings> widgets) {
        int requests = 0;
        for (final String tag : tags) {
            requests += widgets.stream()
                    .filter(widget -> widget.refreshesItself() && widget.shows(tag))
                    .mapToInt(widget -> 24 / widget.getRefreshHours())
                    .max().orElse(0);
        }
        return requests;
    }

    static boolean isMoreThanAllowed(final int perDay) {
        return perDay > AppleRequestGate.MAX_PER_DAY_AUTOMATIC;
    }
}
