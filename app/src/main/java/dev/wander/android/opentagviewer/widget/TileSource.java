package dev.wander.android.opentagviewer.widget;

/**
 * Where the widget's map tiles come from. Replaceable through {@code AppDependencies}, so that no
 * test downloads one.
 */
public interface TileSource extends StoredTiles {

    /** Whether the stored tile has not been current for a week. */
    boolean isWornOut(int zoom, int x, int y);

    /**
     * Fetch the tile and keep it. Blocks for no longer than this.
     *
     * @return whether that worked
     */
    boolean download(int zoom, int x, int y, long atMostMs);
}
