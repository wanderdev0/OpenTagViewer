package dev.wander.android.opentagviewer.ui.maps;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.modules.DatabaseFileArchive;
import org.osmdroid.tileprovider.modules.SqlTileWriter;

import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * What every use of OpenStreetMap's tiles in this app has to do first.
 *
 * <p>Shared by the in-app map and the home screen widget. The widget can run in a process the map
 * was never opened in, and there osmdroid still has its default user agent, with which it refuses
 * to download anything.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class OpenStreetMap {
    private static final String TAG = OpenStreetMap.class.getSimpleName();

    /** Has to be readable on every map made of these tiles: https://www.openstreetmap.org/copyright */
    public static final String CREDIT = "© OpenStreetMap contributors";

    /**
     * Required by OSM's tile usage policy (https://operations.osmfoundation.org/policies/tiles/):
     * a User-Agent that identifies the app, and a place on disk for the tile cache rather than
     * re-fetching what was already drawn a moment ago.
     */
    public static void configure(final Context context) {
        Configuration.getInstance().setUserAgentValue(context.getPackageName());
        final File cacheDir = new File(context.getCacheDir(), "osmdroid");
        Configuration.getInstance().setOsmdroidBasePath(cacheDir);
        Configuration.getInstance().setOsmdroidTileCache(new File(cacheDir, "tiles"));
    }

    private static final AtomicInteger TIMES_FORGOTTEN = new AtomicInteger();

    /** Changes with every {@link #forgetTiles}, for a download that was under way meanwhile. */
    public static int timesForgotten() {
        return TIMES_FORGOTTEN.get();
    }

    /**
     * Delete every map tile kept on this phone. Together they show, street by street, where the
     * tags have been.
     *
     * <p><b>The cache is emptied and stays open.</b> osmdroid cleans up on threads of its own, and
     * one that finds the cache closed takes the app down, in the middle of an erase. Never fails
     * itself either: what it follows is done and must not be reported as if it were not.
     */
    public static void forgetTiles(final Context context) {
        TIMES_FORGOTTEN.incrementAndGet();
        try {
            configure(context);
            if (Configuration.getInstance().getOsmdroidTileCache().exists()) {
                new Tiles().empty();
            }
        } catch (final RuntimeException e) {
            Log.e(TAG, "Could not delete the map tiles", e);
        }
    }

    /** osmdroid's cache, for the way into its database. */
    private static final class Tiles extends SqlTileWriter {
        private void empty() {
            final SQLiteDatabase cache = this.getDb();
            if (cache == null) {
                return;
            }
            cache.delete(DatabaseFileArchive.TABLE, null, null);
            // The deleted pictures are still in the files until this: AGENTS.md rule 24.
            cache.execSQL("VACUUM");
            try (Cursor checkpoint = cache.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
                checkpoint.moveToFirst();
            }
        }
    }
}
