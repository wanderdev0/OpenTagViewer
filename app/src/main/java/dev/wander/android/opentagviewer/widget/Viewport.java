package dev.wander.android.opentagviewer.widget;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Value;

/**
 * Which part of the world a picture shows, and where on it a place lands.
 *
 * <p>Web Mercator, the projection OpenStreetMap's tiles are drawn in: the world is a square from 0
 * to 1 both ways, and a tile at zoom z is one of 2^z by 2^z equal parts of it. Plain arithmetic
 * with no Android types.
 */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
final class Viewport {
    /** As close as a single place is shown: a few streets. */
    static final double CLOSEST_ZOOM = 16.3;
    /** Where the square world ends; beyond it the projection runs off to infinity. */
    private static final double MAX_LATITUDE = 85.05112878;
    private static final int TILE_PX = 256;
    private static final int DEEPEST_TILES = 19;
    /**
     * How large a tile may be drawn, in dp. Larger is easier to read and blurrier: the tiles are
     * 256 pixels, and a phone has two to four pixels per dp.
     */
    private static final double MAX_TILE_DP = 290;

    /** Space along the edges, in pixels, that no place may land in. */
    @Value
    static class Margins {
        float left;
        float top;
        float right;
        float bottom;

        /** Scaled down together where they would take more than this share of the picture. */
        private Margins within(final int width, final int height, final float share) {
            final float across = Math.min(1f, width * share / Math.max(1f, this.left + this.right));
            final float down = Math.min(1f, height * share / Math.max(1f, this.top + this.bottom));
            return new Margins(this.left * across, this.top * down,
                    this.right * across, this.bottom * down);
        }
    }

    /** Which tile it is, in OpenStreetMap's numbering. */
    @Value
    static class Spot {
        int zoom;
        int x;
        int y;
    }

    /** One map tile and the square it is drawn in. */
    @Value
    static class Tile {
        Spot spot;
        float left;
        float top;
        float size;
    }

    private final int width;
    private final int height;
    /** The middle of the picture. X can lie past 1, east of the date line. */
    private final double centreX;
    private final double centreY;
    /** How many pixels the whole world would be across. */
    private final double worldPx;
    private final float density;

    /**
     * The closest view that shows all of these places inside the margins.
     *
     * @param places    at least one
     * @param share     how much of the picture the margins may take at most, 1 for all of it
     * @param levelsOut how many zoom levels to stay back from that
     */
    static Viewport around(@NonNull final List<Position> places, final int width, final int height,
                           final float density, @NonNull final Margins wanted, final float share,
                           final int levelsOut) {
        final Margins margins = wanted.within(width, height, share);
        final double innerWidth = width - margins.left - margins.right;
        final double innerHeight = height - margins.top - margins.bottom;

        final double[] acrossTheWorld = shortestSpan(places);
        double top = 1;
        double bottom = 0;
        for (final Position place : places) {
            final double y = worldY(place.getLatitude());
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
        }

        final double spanX = acrossTheWorld[1] - acrossTheWorld[0];
        final double spanY = bottom - top;
        final double closest = worldAt(CLOSEST_ZOOM, density);
        final double worldPx = Math.max(worldAt(0, density), Math.min(closest, Math.min(
                spanX > 0 ? innerWidth / spanX : closest,
                spanY > 0 ? innerHeight / spanY : closest)) / (1 << levelsOut));

        // The middle of the places goes to the middle of what the margins leave.
        final double centreX = (acrossTheWorld[0] + acrossTheWorld[1]) / 2
                + (width / 2.0 - (margins.left + innerWidth / 2)) / worldPx;
        final double centreY = (top + bottom) / 2
                + (height / 2.0 - (margins.top + innerHeight / 2)) / worldPx;
        return new Viewport(width, height, centreX, keepOnTheMap(centreY, height, worldPx),
                worldPx, density);
    }

    private static double worldAt(final double zoom, final float density) {
        return TILE_PX * Math.pow(2, zoom) * density;
    }

    /** No band of nothing above the north or below the south, unless the world is too small. */
    private static double keepOnTheMap(final double centreY, final int height, final double worldPx) {
        final double half = height / 2.0 / worldPx;
        return half >= 0.5 ? 0.5 : Math.max(half, Math.min(1 - half, centreY));
    }

    /**
     * West and east of the narrowest strip holding every place, going over the date line if that
     * is shorter. Fiji and Samoa are neighbours, not opposite ends of the map.
     */
    private static double[] shortestSpan(final List<Position> places) {
        final double[] x = new double[places.size()];
        for (int i = 0; i < x.length; i++) {
            x[i] = worldX(places.get(i).getLongitude());
        }
        Arrays.sort(x);

        double widestGap = x[0] + 1 - x[x.length - 1];
        double west = x[0];
        double east = x[x.length - 1];
        for (int i = 1; i < x.length; i++) {
            if (x[i] - x[i - 1] > widestGap) {
                widestGap = x[i] - x[i - 1];
                west = x[i];
                east = x[i - 1] + 1;
            }
        }
        return new double[]{west, east};
    }

    private static double worldX(final double longitude) {
        final double x = (longitude + 180) / 360;
        return x - Math.floor(x);
    }

    private static double worldY(final double latitude) {
        final double phi = Math.toRadians(
                Math.max(-MAX_LATITUDE, Math.min(MAX_LATITUDE, latitude)));
        final double y = (1 - Math.log(Math.tan(phi) + 1 / Math.cos(phi)) / Math.PI) / 2;
        return Math.max(0, Math.min(1, y));
    }

    float x(final double longitude) {
        final double fromCentre = worldX(longitude) - this.centreX;
        // The nearest of the world's repetitions.
        return (float) (this.width / 2.0 + (fromCentre - Math.rint(fromCentre)) * this.worldPx);
    }

    float y(final double latitude) {
        return (float) (this.height / 2.0 + (worldY(latitude) - this.centreY) * this.worldPx);
    }

    /** The tiles that cover this view, and no others. */
    List<Tile> tiles() {
        final double zoom = Math.log(this.worldPx / this.density / TILE_PX) / Math.log(2);
        final int level = (int) Math.max(0, Math.min(DEEPEST_TILES,
                Math.ceil(zoom - Math.log(MAX_TILE_DP / TILE_PX) / Math.log(2))));
        final int count = 1 << level;
        final double size = this.worldPx / count;
        final double left = this.width / 2.0 - this.centreX * this.worldPx;
        final double top = this.height / 2.0 - this.centreY * this.worldPx;

        final List<Tile> tiles = new ArrayList<>();
        final int firstRow = Math.max(0, (int) Math.floor(-top / size));
        final int lastRow = Math.min(count - 1, (int) Math.ceil((this.height - top) / size) - 1);
        final int lastColumn = (int) Math.ceil((this.width - left) / size) - 1;
        for (int row = firstRow; row <= lastRow; row++) {
            for (int column = (int) Math.floor(-left / size); column <= lastColumn; column++) {
                tiles.add(new Tile(new Spot(level, Math.floorMod(column, count), row),
                        (float) (left + column * size), (float) (top + row * size), (float) size));
            }
        }
        return tiles;
    }
}
