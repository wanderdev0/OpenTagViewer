package dev.wander.android.opentagviewer.widget;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.MediumTest;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.osmdroid.tileprovider.modules.SqlTileWriter;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.MapTileIndex;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;

import dev.wander.android.opentagviewer.ui.maps.OpenStreetMap;

/**
 * The tiles kept on the phone show, street by street, where the tags were. "Erase all data" takes
 * them too. With osmdroid's real cache, and without a download.
 */
@MediumTest
@RunWith(AndroidJUnit4.class)
public class ForgettingTheMapTilesTest {
    private static final int ZOOM = 15;
    private static final int X = 16_592;
    private static final int Y = 11_272;

    private final Context context = getInstrumentation().getTargetContext();

    private void keepATile() {
        final ByteArrayOutputStream png = new ByteArrayOutputStream();
        Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, png);
        new SqlTileWriter().saveFile(TileSourceFactory.MAPNIK,
                MapTileIndex.getTileIndex(ZOOM, X, Y),
                new ByteArrayInputStream(png.toByteArray()), Long.MAX_VALUE);
    }

    /** Read byte for byte: a deleted row can stay in a database's file or beside it. */
    private boolean aPictureIsOnDisk() throws IOException {
        final File[] files = new File(this.context.getCacheDir(), "osmdroid/tiles").listFiles();
        for (final File file : files == null ? new File[0] : files) {
            if (new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1)
                    .contains("PNG\r\n")) {
                return true;
            }
        }
        return false;
    }

    /**
     * osmdroid tidies up on threads of its own, started by a new cache and by keeping a tile. One
     * that found the cache closed took the app down in the middle of the erase.
     */
    @Test
    public void osmdroidTidyingUpMeanwhileIsNotDisturbed() throws InterruptedException {
        final AtomicReference<Throwable> crash = new AtomicReference<>();
        final Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> crash.set(error));
        try {
            for (int i = 0; i < 100 && crash.get() == null; i++) {
                this.keepATile();
                final Thread tidying = new Thread(() -> new SqlTileWriter().runCleanupOperation());
                tidying.start();
                OpenStreetMap.forgetTiles(this.context);
                tidying.join();
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before);
        }
        assertNull(crash.get());
    }

    @Test
    public void afterAnEraseNoTileIsLeftNotEvenInTheFileAndTheNextMapWorks() throws IOException {
        final OsmTiles tiles = new OsmTiles(this.context);
        this.keepATile();
        assertTrue(tiles.has(ZOOM, X, Y));
        assertTrue("this looks in the wrong place", this.aPictureIsOnDisk());

        OpenStreetMap.forgetTiles(this.context);
        assertFalse(this.aPictureIsOnDisk());
        assertFalse(tiles.has(ZOOM, X, Y));

        this.keepATile();
        assertTrue("the cache cannot be used again", tiles.has(ZOOM, X, Y));
    }
}
