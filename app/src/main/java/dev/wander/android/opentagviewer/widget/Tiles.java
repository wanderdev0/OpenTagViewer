package dev.wander.android.opentagviewer.widget;

import androidx.annotation.NonNull;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Brings in the tiles a widget needs, before it is drawn.
 *
 * <p><b>Only something a person just did may.</b> OpenStreetMap's servers are run on donations, and
 * their policy allows fetching what somebody is looking at, not what a background job thinks they
 * might. So the automatic refresh and everything the system starts draw from the cache.
 * https://operations.osmfoundation.org/policies/tiles/
 */
final class Tiles {
    /** For all of them together. On a network this slow, a second tap brings the rest. */
    static final long ALL_MS = 40_000L;
    static final long EACH_MS = 15_000L;

    enum Use {
        /** Never download. */
        STORED,
        /** Download what is missing. */
        COMPLETE,
        /** And replace what is worn out. */
        FRESH
    }

    private final TileSource source;
    private final Use use;
    private final LongSupplier clock;
    private final BooleanSupplier isOver;
    /** Tiles already looked at. Light and dark, upright and sideways need many of the same. */
    private final Set<Viewport.Spot> seen = new HashSet<>();
    private final long until;
    private boolean failed;

    /**
     * @param clock  in milliseconds, and not one a user can set
     * @param isOver whether to stop here: the job has ended, or the tags on the map were removed
     */
    Tiles(@NonNull final TileSource source, @NonNull final Use use,
          @NonNull final LongSupplier clock, @NonNull final BooleanSupplier isOver) {
        this.source = source;
        this.use = use;
        this.clock = clock;
        this.isOver = isOver;
        this.until = clock.getAsLong() + ALL_MS;
    }

    void bringIn(@NonNull final List<Viewport.Tile> tiles) {
        for (final Viewport.Tile tile : tiles) {
            final Viewport.Spot spot = tile.getSpot();
            if (!this.seen.add(spot) || !this.isWanted(spot)) {
                continue;
            }
            final long left = this.until - this.clock.getAsLong();
            // One failure is the network or the server, and the next tile would meet it too.
            if (this.failed || left <= 0 || this.isOver.getAsBoolean()) {
                return;
            }
            this.failed = !this.source.download(
                    spot.getZoom(), spot.getX(), spot.getY(), Math.min(EACH_MS, left));
        }
    }

    private boolean isWanted(final Viewport.Spot spot) {
        if (this.use == Use.STORED) {
            return false;
        }
        return !this.source.has(spot.getZoom(), spot.getX(), spot.getY())
                || this.use == Use.FRESH
                && this.source.isWornOut(spot.getZoom(), spot.getX(), spot.getY());
    }
}
