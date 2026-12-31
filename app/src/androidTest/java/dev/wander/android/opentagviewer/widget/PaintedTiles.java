package dev.wander.android.opentagviewer.widget;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A map server that is a paintbrush. Nothing is stored until it was "downloaded". */
final class PaintedTiles implements TileSource {
    private final Set<String> stored = ConcurrentHashMap.newKeySet();
    private volatile int downloads;
    /** What a download does first. A test makes it hang. */
    private volatile Runnable slowness = () -> { };
    private volatile boolean isTooLarge;

    PaintedTiles withDownloadsThat(final Runnable takeTheirTime) {
        this.slowness = takeTheirTime;
        return this;
    }

    PaintedTiles thatDoNotFitIntoMemory() {
        this.isTooLarge = true;
        return this;
    }

    int downloads() {
        return this.downloads;
    }

    private static String key(final int zoom, final int x, final int y) {
        return zoom + "/" + x + "/" + y;
    }

    @Override
    public Bitmap stored(final int zoom, final int x, final int y) {
        if (this.isTooLarge) {
            throw new OutOfMemoryError("a test said so");
        }
        return this.stored.contains(key(zoom, x, y)) ? paint() : null;
    }

    @Override
    public boolean has(final int zoom, final int x, final int y) {
        return this.stored.contains(key(zoom, x, y));
    }

    @Override
    public boolean isWornOut(final int zoom, final int x, final int y) {
        return false;
    }

    @Override
    public boolean download(final int zoom, final int x, final int y, final long atMostMs) {
        this.downloads++;
        this.slowness.run();
        this.stored.add(key(zoom, x, y));
        return true;
    }

    /** Land, a park and two streets, in OpenStreetMap's colours. */
    private static Bitmap paint() {
        final Bitmap tile = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(tile);
        canvas.drawColor(0xFFF2EFE9);
        final Paint paint = new Paint();
        paint.setColor(0xFFC8FACC);
        canvas.drawRect(20, 20, 110, 90, paint);
        paint.setColor(0xFFFFFFFF);
        canvas.drawRect(0, 120, 256, 136, paint);
        canvas.drawRect(150, 0, 166, 256, paint);
        return tile;
    }
}
