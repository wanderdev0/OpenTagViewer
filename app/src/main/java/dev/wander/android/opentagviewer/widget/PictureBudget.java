package dev.wander.android.opentagviewer.widget;

import lombok.Value;

/**
 * How large a picture may be.
 *
 * <p>Android refuses a widget whose pictures together hold more than one and a half screens, by
 * throwing. A widget can carry four: upright and sideways, each light and dark. They share half of
 * what is allowed.
 */
@Value
class PictureBudget {
    private static final int FULL_COLOUR = 4;
    private static final int LESS_COLOUR = 2;

    int width;
    int height;
    /** Whether to spend four bytes on a pixel rather than two. */
    boolean fullColour;

    static long total(final int screenWidth, final int screenHeight) {
        return (long) screenWidth * screenHeight * FULL_COLOUR * 3 / 2 / 2;
    }

    /** The best picture for this size: sharp first, then full colour. */
    static PictureBudget of(final int width, final int height, final long bytes) {
        final long pixels = Math.max(1, (long) width * height);
        if (pixels * FULL_COLOUR <= bytes) {
            return new PictureBudget(width, height, true);
        }
        final double scale = Math.min(1, Math.sqrt((double) bytes / (pixels * LESS_COLOUR)));
        return new PictureBudget(Math.max(1, (int) (width * scale)),
                Math.max(1, (int) (height * scale)), false);
    }
}
