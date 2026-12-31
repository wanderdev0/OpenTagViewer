package dev.wander.android.opentagviewer.widget;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import dev.wander.android.opentagviewer.ui.maps.OpenStreetMap;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Draws the map of a widget: tiles, paths, pins, names, and the credit.
 *
 * <p>Drawn here rather than by a map SDK. A home screen can only show a picture, Google's snapshots
 * may not leave the app, and osmdroid's need a thread with a looper and never answer when offline.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class MapPicture {
    private static final float OUTLINE_DP = 1.5f;
    private static final float NAME_DP = 11.5f;
    private static final float SIMPLIFY_DP = 0.75f;
    /** How many levels less detailed a stand-in may be before it is only a blur. */
    private static final int STAND_IN_LEVELS = 2;

    @Getter
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    static final class Drawn {
        private final Bitmap picture;
        /** Whether a tile was missing, stand-ins included. */
        private final boolean incomplete;
    }

    private final Canvas canvas;
    private final MapLook look;
    private final Viewport viewport;
    /** Pixels per dp in this picture, which can be smaller than the screen's. */
    private final float dp;

    private boolean incomplete;

    /**
     * @param widthDp how wide the picture will be on the home screen
     * @param start   where the paths' period starts, for how old a piece of path is
     */
    static Drawn draw(@NonNull final PictureBudget size, final int widthDp,
                      @NonNull final MapWidgetSettings settings, @NonNull final MapLook look,
                      @NonNull final List<TagOnMap> tags, @NonNull final StoredTiles tiles,
                      final long start, final long now) {
        final Bitmap bitmap = Bitmap.createBitmap(size.getWidth(), size.getHeight(),
                size.isFullColour() ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565);
        final Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(look.getPaper());

        final float dp = (float) size.getWidth() / widthDp;
        final Viewport viewport = look.isTiled()
                ? Framing.stored(size, widthDp, settings, tags, tiles)
                : Framing.wanted(size, widthDp, settings, tags);
        if (viewport == null) {
            return new Drawn(bitmap, false);
        }

        final MapPicture picture = new MapPicture(canvas, look, viewport, dp);
        if (look.isTiled()) {
            picture.drawTiles(tiles);
        }
        for (final TagOnMap tag : tags) {
            picture.drawPath(tag, settings.getThickness().getDp() * dp, start, now);
        }
        picture.drawPins(tags, settings.isNamesOnMap());
        if (look.isTiled()) {
            picture.drawCredit();
        }
        return new Drawn(bitmap, picture.incomplete);
    }

    /** The tiles {@link #draw} would like to have, given the same arguments. */
    static List<Viewport.Tile> tilesFor(
            @NonNull final PictureBudget size, final int widthDp,
            @NonNull final MapWidgetSettings settings, @NonNull final List<TagOnMap> tags) {
        final Viewport viewport = Framing.wanted(size, widthDp, settings, tags);
        return viewport == null ? List.of() : viewport.tiles();
    }

    private void drawTiles(final StoredTiles tiles) {
        final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        if (this.look.getFilter() != null) {
            paint.setColorFilter(new ColorMatrixColorFilter(this.look.getFilter()));
        }
        for (final Viewport.Tile tile : this.viewport.tiles()) {
            // Whole pixels, from the same sums on both sides of a seam, so none shows.
            final RectF where = new RectF(Math.round(tile.getLeft()), Math.round(tile.getTop()),
                    Math.round(tile.getLeft() + tile.getSize()),
                    Math.round(tile.getTop() + tile.getSize()));
            final Viewport.Spot spot = tile.getSpot();
            final Bitmap bitmap = tiles.stored(spot.getZoom(), spot.getX(), spot.getY());
            if (bitmap != null) {
                this.canvas.drawBitmap(bitmap, null, where, paint);
            } else {
                this.incomplete = true;
                this.drawStandIn(spot, where, tiles, paint);
            }
        }
    }

    /** The same ground from a less detailed tile, if there is one. */
    private void drawStandIn(final Viewport.Spot tile, final RectF where, final StoredTiles tiles,
                             final Paint paint) {
        for (int up = 1; up <= Math.min(STAND_IN_LEVELS, tile.getZoom()); up++) {
            final Bitmap parent = tiles.stored(
                    tile.getZoom() - up, tile.getX() >> up, tile.getY() >> up);
            if (parent == null) {
                continue;
            }
            final int part = parent.getWidth() >> up;
            final int left = (tile.getX() - ((tile.getX() >> up) << up)) * part;
            final int top = (tile.getY() - ((tile.getY() >> up) << up)) * part;
            this.canvas.drawBitmap(
                    parent, new Rect(left, top, left + part, top + part), where, paint);
            return;
        }
    }

    private void drawPath(final TagOnMap tag, final float thickness, final long start, final long now) {
        final List<TagPath.Line> lines = TagPath.of(tag.getPath(), this.viewport, start, now,
                SIMPLIFY_DP * this.dp).getLines();
        final int colour = this.look.tagColour(tag.getColour());

        final Paint solid = stroke(thickness);
        final Paint guess = stroke(thickness * 0.55f);
        guess.setPathEffect(new DashPathEffect(new float[]{5 * this.dp, 6 * this.dp}, 0));

        // All of the outline first, or each piece would cut into the one before it.
        solid.setColor(this.look.outline());
        solid.setStrokeWidth(thickness + 2 * OUTLINE_DP * this.dp);
        for (final TagPath.Line line : lines) {
            if (!line.isGuess()) {
                this.drawLine(line, solid);
            }
        }
        solid.setStrokeWidth(thickness);
        for (final TagPath.Line line : lines) {
            final Paint paint = line.isGuess() ? guess : solid;
            paint.setColor(this.look.faded(colour, line.getRecency()));
            this.drawLine(line, paint);
        }
    }

    private static Paint stroke(final float width) {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(width);
        return paint;
    }

    private void drawLine(final TagPath.Line line, final Paint paint) {
        // A path and not drawLine, which ignores dashes on some versions.
        final Path path = new Path();
        path.moveTo(line.getFromX(), line.getFromY());
        path.lineTo(line.getToX(), line.getToY());
        this.canvas.drawPath(path, paint);
    }

    private void drawPins(final List<TagOnMap> tags, final boolean withNames) {
        final List<TagOnMap> shown = new ArrayList<>(tags);
        shown.removeIf(tag -> tag.getNewest() == null);
        final List<PinFan.Point> points = Framing.points(this.viewport, shown);
        final List<PinFan.Pin> pins = Framing.pins(this.viewport, shown, this.dp);

        final List<Integer> northFirst = new ArrayList<>();
        for (int i = 0; i < shown.size(); i++) {
            northFirst.add(i);
        }
        // The one further south is in front, as if they stood on the map.
        northFirst.sort(Comparator.comparingDouble(i -> points.get(i).getY()));
        for (final int i : northFirst) {
            this.drawPin(shown.get(i), points.get(i), pins.get(i));
        }
        if (withNames) {
            // After all the pins, or the next one would be drawn over them.
            for (final int i : northFirst) {
                this.drawName(shown.get(i), pins.get(i));
            }
        }
    }

    private void drawPin(final TagOnMap tag, final PinFan.Point point, final PinFan.Pin pin) {
        final float radius = Framing.PIN_RADIUS_DP * this.dp;
        final float x = pin.getHeadX();
        final float y = pin.getHeadY();
        final int colour = this.look.tagColour(tag.getColour());

        final Path shape = new Path();
        shape.addArc(new RectF(x - radius, y - radius, x + radius, y + radius),
                150 + pin.getLean(), 240);
        shape.lineTo(point.getX(), point.getY());
        shape.close();

        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(2 * OUTLINE_DP * this.dp);
        paint.setColor(this.look.outline());
        this.canvas.drawPath(shape, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colour);
        this.canvas.drawPath(shape, paint);
        paint.setColor(this.look.outline());
        this.canvas.drawCircle(x, y, radius * 0.78f, paint);
        // Upright, however the pin leans.
        tag.getBadge().draw(this.canvas, this.look, colour, x, y, radius * 1.15f);
    }

    private void drawName(final TagOnMap tag, final PinFan.Pin pin) {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(NAME_DP * this.dp);
        final float beside = (Framing.PIN_RADIUS_DP + 4) * this.dp;
        final float width = paint.measureText(tag.getName());
        final float baseline = pin.getHeadY() + NAME_DP * 0.35f * this.dp;
        final int colour = this.look.tagColour(tag.getColour());
        final float room = this.canvas.getWidth();

        if (pin.isInAFan() && Math.abs(pin.getLean()) < 1) {
            // Between two others, so there is only room above.
            this.drawOutlined(tag.getName(),
                    Math.max(2 * this.dp, Math.min(room - width, pin.getHeadX() - width / 2)),
                    pin.getHeadY() - beside, paint, colour);
            return;
        }
        // On the side it leans to. To the right if upright, unless it would leave the picture there.
        final boolean fitsRight = pin.getHeadX() + beside + width <= room;
        if (pin.isInAFan() && !(pin.getLean() > 0
                ? fitsRight : pin.getHeadX() - beside - width >= 0)) {
            // It would cover the pins it stands with. The legend has the name by its colour.
            return;
        }
        final boolean right = pin.isInAFan() ? pin.getLean() > 0 : fitsRight;
        this.drawOutlined(tag.getName(), right ? pin.getHeadX() + beside
                : Math.max(2 * this.dp, pin.getHeadX() - beside - width), baseline, paint, colour);
    }

    private void drawOutlined(final String text, final float left, final float baseline,
                              final Paint paint, final int colour) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(3 * this.dp);
        paint.setColor(this.look.outline());
        this.canvas.drawText(text, left, baseline, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colour);
        this.canvas.drawText(text, left, baseline, paint);
    }

    /** In the picture and over everything, so that nothing can hide it. */
    private void drawCredit() {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(Framing.CREDIT_DP * this.dp);
        final float padding = 3 * this.dp;
        final float room = this.canvas.getWidth() - 2 * padding;
        final float wanted = paint.measureText(OpenStreetMap.CREDIT);
        if (wanted > room) {
            paint.setTextSize(paint.getTextSize() * room / wanted);
        }
        final float width = paint.measureText(OpenStreetMap.CREDIT);
        final float right = this.canvas.getWidth();
        final float bottom = this.canvas.getHeight();

        paint.setColor((this.look.getPaper() & 0x00FFFFFF) | 0xD9000000);
        this.canvas.drawRect(right - width - 2 * padding,
                bottom - paint.getTextSize() - 1.6f * padding, right, bottom, paint);
        paint.setColor(this.look.isDark() ? 0xFFE3E3E3 : 0xFF263238);
        this.canvas.drawText(OpenStreetMap.CREDIT, right - width - padding,
                bottom - 1.4f * padding, paint);
    }
}
