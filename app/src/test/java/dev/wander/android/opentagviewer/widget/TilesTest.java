package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.wander.android.opentagviewer.widget.Viewport.Spot;
import dev.wander.android.opentagviewer.widget.Viewport.Tile;

/** When a map tile may be downloaded, and for how long. */
public class TilesTest {
    private long now = 1_000_000L;
    private boolean over;

    private final class Source implements TileSource {
        private final Set<String> stored = new HashSet<>();
        private boolean wornOut;
        private boolean serverIsUp = true;
        private long takes;
        private final List<String> downloads = new ArrayList<>();
        private final List<Long> patience = new ArrayList<>();

        @Override
        public Bitmap stored(final int zoom, final int x, final int y) {
            throw new AssertionError("nothing is drawn here");
        }

        @Override
        public boolean has(final int zoom, final int x, final int y) {
            return this.stored.contains(zoom + "/" + x + "/" + y);
        }

        @Override
        public boolean isWornOut(final int zoom, final int x, final int y) {
            return this.wornOut;
        }

        @Override
        public boolean download(final int zoom, final int x, final int y, final long atMostMs) {
            this.downloads.add(zoom + "/" + x + "/" + y);
            this.patience.add(atMostMs);
            TilesTest.this.now += Math.min(this.takes, atMostMs);
            return this.serverIsUp && this.takes <= atMostMs;
        }
    }

    private final Source source = new Source();

    private Tiles tiles(final Tiles.Use use) {
        return new Tiles(this.source, use, () -> this.now, () -> this.over);
    }

    private static List<Tile> row(final int... columns) {
        final List<Tile> tiles = new ArrayList<>();
        for (final int column : columns) {
            tiles.add(new Tile(new Spot(15, column, 2), 0, 0, 256));
        }
        return tiles;
    }

    @Test
    public void aRedrawNobodyAskedForDownloadsNothing() {
        this.source.wornOut = true;
        this.tiles(Tiles.Use.STORED).bringIn(row(1, 2, 3));

        assertEquals(List.of(), this.source.downloads);
    }

    @Test
    public void whatIsMissingIsDownloadedAndWhatIsOldIsNot() {
        this.source.stored.add("15/1/2");
        this.source.wornOut = true;
        this.tiles(Tiles.Use.COMPLETE).bringIn(row(1, 3));

        assertEquals(List.of("15/3/2"), this.source.downloads);
    }

    @Test
    public void theRefreshButtonAlsoReplacesWhatIsWornOut() {
        this.source.stored.add("15/1/2");
        this.tiles(Tiles.Use.FRESH).bringIn(row(1));
        assertEquals(List.of(), this.source.downloads);

        this.source.wornOut = true;
        this.tiles(Tiles.Use.FRESH).bringIn(row(1));
        assertEquals(List.of("15/1/2"), this.source.downloads);
    }

    @Test
    public void aTileThatSeveralPicturesNeedIsAskedForOnce() {
        final Tiles tiles = this.tiles(Tiles.Use.COMPLETE);
        tiles.bringIn(row(1, 2, 1));
        tiles.bringIn(row(2, 1));

        assertEquals(List.of("15/1/2", "15/2/2"), this.source.downloads);
    }

    @Test
    public void afterOneFailureNoOtherIsTried() {
        this.source.serverIsUp = false;
        final Tiles tiles = this.tiles(Tiles.Use.COMPLETE);
        tiles.bringIn(row(1, 2, 3));
        tiles.bringIn(row(4, 5));

        assertEquals(1, this.source.downloads.size());
    }

    @Test
    public void allOfThemTogetherHaveFortySeconds() {
        this.source.takes = 9_000L;
        final long before = this.now;
        this.tiles(Tiles.Use.COMPLETE).bringIn(row(1, 2, 3, 4, 5, 6, 7, 8, 9, 10));

        assertEquals("the fifth gets what is left", List.of(15_000L, 15_000L, 15_000L, 13_000L,
                4_000L), this.source.patience);
        assertTrue(this.now - before <= Tiles.ALL_MS);
    }

    @Test
    public void nothingMoreIsDownloadedOnceItIsOver() {
        this.over = true;
        this.tiles(Tiles.Use.COMPLETE).bringIn(row(1, 2, 3));

        assertEquals("for tags that were removed meanwhile", List.of(), this.source.downloads);
    }
}
