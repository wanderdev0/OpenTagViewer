package dev.wander.android.opentagviewer.widget;

import android.graphics.Bitmap;

import androidx.annotation.Nullable;

/**
 * Map tiles that are on this phone already.
 *
 * <p>All that drawing gets to see. So a picture is never made while something downloads, and
 * nothing that waits for a picture waits for a server.
 */
public interface StoredTiles {

    boolean has(int zoom, int x, int y);

    /** The tile as kept on this phone, however old, or null. */
    @Nullable
    Bitmap stored(int zoom, int x, int y);
}
