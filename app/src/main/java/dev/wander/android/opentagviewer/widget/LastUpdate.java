package dev.wander.android.opentagviewer.widget;

import java.util.List;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** What "Updated" on a widget may claim: that all of it is at least this fresh. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LastUpdate {

    /**
     * When Apple last answered about the tag it was asked about longest ago, or 0 if that cannot be
     * said.
     *
     * <p>The oldest and not the newest. A refresh can leave tags out, and other widgets and the app
     * ask about tags of their own, and none of that is an update of this widget.
     *
     * <p>Tags are not counted that would hold the time back for good: those nobody asks Apple about,
     * and those Apple never answered about, which show the time of their position beside them.
     */
    static long of(final List<TagOnMap> tags) {
        long oldest = Long.MAX_VALUE;
        for (final TagOnMap tag : tags) {
            if (tag.isAskedAbout() && tag.getNewest() != null && tag.getAnsweredAt() != null) {
                oldest = Math.min(oldest, tag.getAnsweredAt());
            }
        }
        return oldest == Long.MAX_VALUE ? 0L : oldest;
    }
}
