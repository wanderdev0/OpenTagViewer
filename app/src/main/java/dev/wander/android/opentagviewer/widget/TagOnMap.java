package dev.wander.android.opentagviewer.widget;

import android.graphics.Canvas;

import androidx.annotation.Nullable;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** One tag as a widget shows it. */
@Getter
@AllArgsConstructor
final class TagOnMap {

    /** What is drawn inside a tag's pin: its emoji or its icon. */
    interface Badge {
        void draw(Canvas canvas, MapLook look, int colour, float centreX, float centreY, float size);
    }

    private final String beaconId;
    private final String name;
    /** Which of the widget's colours it has. */
    private final int colour;
    private final Badge badge;
    /** The newest position held, however old, or null. */
    @Nullable
    private final Position newest;
    /** The chosen period, oldest first. */
    private final List<Position> path;
    /** Whether Apple is still asked about it: not a Google tracker, and not given up on. */
    private final boolean isAskedAbout;
    /** When Apple last said how things stand with it, or null if that was never seen. */
    @Nullable
    private final Long answeredAt;
}
