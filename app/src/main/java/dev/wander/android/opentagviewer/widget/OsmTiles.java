package dev.wander.android.opentagviewer.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.Log;

import androidx.annotation.Nullable;

import org.osmdroid.tileprovider.modules.SqlTileWriter;
import org.osmdroid.tileprovider.modules.TileDownloader;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.MapTileIndex;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import dev.wander.android.opentagviewer.ui.maps.OpenStreetMap;

/**
 * OpenStreetMap's tiles, through osmdroid's cache and downloader.
 *
 * <p>The same cache the in-app map fills, so an area seen there costs the widget no download, and
 * the other way round.
 */
public final class OsmTiles implements TileSource {
    private static final String TAG = OsmTiles.class.getSimpleName();

    private static final long WEEK_MS = 7 * 24 * 3_600_000L;
    /** osmdroid sets no timeout, so a download is waited for from another thread. */
    private static final ExecutorService DOWNLOADS = Executors.newCachedThreadPool(task -> {
        final Thread thread = new Thread(task, "widget-tile");
        thread.setDaemon(true);
        return thread;
    });

    private final Context context;
    private final SqlTileWriter store;
    private final TileDownloader downloader = new TileDownloader();

    public OsmTiles(final Context context) {
        this.context = context.getApplicationContext();
        // Before the store: it opens its database where this says.
        OpenStreetMap.configure(this.context);
        this.store = new SqlTileWriter();
    }

    @Nullable
    @Override
    public Bitmap stored(final int zoom, final int x, final int y) {
        try {
            final Drawable tile = this.store.loadTile(
                    TileSourceFactory.MAPNIK, MapTileIndex.getTileIndex(zoom, x, y));
            return tile instanceof BitmapDrawable ? ((BitmapDrawable) tile).getBitmap() : null;
        } catch (final Exception e) {
            Log.w(TAG, "Could not read a stored map tile", e);
            return null;
        }
    }

    @Override
    public boolean has(final int zoom, final int x, final int y) {
        return this.store.exists(TileSourceFactory.MAPNIK, MapTileIndex.getTileIndex(zoom, x, y));
    }

    /**
     * Counted from when the tile expired, because when it was downloaded is not kept. The server
     * lets one live for hours to days, so this is a week or a little more, never less.
     */
    @Override
    public boolean isWornOut(final int zoom, final int x, final int y) {
        final Long expired = this.store.getExpirationTimestamp(
                TileSourceFactory.MAPNIK, MapTileIndex.getTileIndex(zoom, x, y));
        return expired != null && System.currentTimeMillis() - expired > WEEK_MS;
    }

    @Override
    public boolean download(final int zoom, final int x, final int y, final long atMostMs) {
        final Future<Boolean> tile = DOWNLOADS.submit(() -> this.downloadNow(zoom, x, y));
        try {
            return tile.get(atMostMs, TimeUnit.MILLISECONDS);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (final Exception e) {
            tile.cancel(true);
            Log.w(TAG, "Could not download a map tile", e);
            return false;
        }
    }

    private boolean downloadNow(final int zoom, final int x, final int y) throws Exception {
        final int before = OpenStreetMap.timesForgotten();
        final Drawable tile = this.downloader.downloadTile(
                MapTileIndex.getTileIndex(zoom, x, y), this.store, TileSourceFactory.MAPNIK);
        if (before != OpenStreetMap.timesForgotten()) {
            // Everything was erased while this one was on its way, and it was kept just now.
            OpenStreetMap.forgetTiles(this.context);
            return false;
        }
        return tile != null;
    }
}
