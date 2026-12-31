package dev.wander.android.opentagviewer.widget;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import dev.wander.android.opentagviewer.widget.MapWidgetSettings.View;
import dev.wander.android.opentagviewer.widget.Viewport.Margins;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Which part of the map a widget shows: everything on it, clear of the two buttons, and as close as
 * the tiles on this phone allow.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class Framing {
    /** The two buttons lie side by side over the top right corner of the picture. */
    static final int BUTTONS_DP = 44;
    static final float PIN_HEIGHT_DP = 34;
    static final float PIN_RADIUS_DP = 13;
    static final float CREDIT_DP = 9;

    /** How far to step back for a sharp picture. Beyond that the tags are lost in it. */
    private static final int LEVELS_OUT = 3;

    /** The view to have, whatever that needs. Null when there is no position to show. */
    @Nullable
    static Viewport wanted(@NonNull final PictureBudget size, final int widthDp,
                           @NonNull final MapWidgetSettings settings,
                           @NonNull final List<TagOnMap> tags) {
        return of(size, widthDp, settings, tags, 0);
    }

    /**
     * The closest view whose tiles are all here. The wanted one again when none is: a blurred map
     * of the right place still says more than a sharp one of the whole country.
     */
    @Nullable
    static Viewport stored(@NonNull final PictureBudget size, final int widthDp,
                           @NonNull final MapWidgetSettings settings,
                           @NonNull final List<TagOnMap> tags, @NonNull final StoredTiles tiles) {
        for (int out = 0; out <= LEVELS_OUT; out++) {
            final Viewport view = of(size, widthDp, settings, tags, out);
            if (view == null || view.tiles().stream().map(Viewport.Tile::getSpot).allMatch(
                    spot -> tiles.has(spot.getZoom(), spot.getX(), spot.getY()))) {
                return view;
            }
        }
        return wanted(size, widthDp, settings, tags);
    }

    @Nullable
    private static Viewport of(final PictureBudget size, final int widthDp,
                               final MapWidgetSettings settings, final List<TagOnMap> tags,
                               final int levelsOut) {
        final List<Position> places = placesToShow(settings.getView(), tags);
        if (places.isEmpty()) {
            return null;
        }
        final float dp = (float) size.getWidth() / widthDp;
        final int count = tags.size();
        // Room for pins that lean to the side, and with four of them below their point: PinFan.
        final float beside = (count > 3 ? 44 : count > 1 ? 36 : 20) * dp;
        final float below = (CREDIT_DP + (count > 3 ? 23 : 9)) * dp;

        // A strip as high as the buttons is a lot of a small widget. So it is only kept free, for
        // the pins and not just their points, when a pin would lie under a button otherwise.
        final Viewport usual = Viewport.around(places, size.getWidth(), size.getHeight(), dp,
                new Margins(beside, (BUTTONS_DP + 4) * dp, beside, below), 2 / 3f, levelsOut);
        final int hidden = underTheButtons(usual, tags, dp);
        if (hidden == 0) {
            return usual;
        }
        final Viewport lower = Viewport.around(places, size.getWidth(), size.getHeight(), dp,
                new Margins(beside, (BUTTONS_DP + PIN_HEIGHT_DP + (count > 5 ? 8 : 2)) * dp, beside,
                        below), 0.9f, levelsOut);
        return underTheButtons(lower, tags, dp) < hidden ? lower : usual;
    }

    /** How many pins' heads touch the buttons. */
    static int underTheButtons(final Viewport view, final List<TagOnMap> tags, final float dp) {
        final float left = view.getWidth() - 2 * BUTTONS_DP * dp;
        final float bottom = BUTTONS_DP * dp;
        int count = 0;
        for (final PinFan.Pin pin : pins(view, tags, dp)) {
            final float across = Math.max(0, left - pin.getHeadX());
            final float down = Math.max(0, pin.getHeadY() - bottom);
            if (pin.getHeadX() < view.getWidth() && pin.getHeadY() > 0
                    && Math.hypot(across, down) < PIN_RADIUS_DP * dp) {
                count++;
            }
        }
        return count;
    }

    /** One for each tag that has a position, in their order. */
    static List<PinFan.Pin> pins(final Viewport view, final List<TagOnMap> tags, final float dp) {
        return PinFan.arrange(points(view, tags), PIN_RADIUS_DP * dp,
                (PIN_HEIGHT_DP - PIN_RADIUS_DP) * dp);
    }

    static List<PinFan.Point> points(final Viewport view, final List<TagOnMap> tags) {
        final List<PinFan.Point> points = new ArrayList<>();
        for (final TagOnMap tag : tags) {
            if (tag.getNewest() != null) {
                points.add(new PinFan.Point(view.x(tag.getNewest().getLongitude()),
                        view.y(tag.getNewest().getLatitude())));
            }
        }
        return points;
    }

    private static List<Position> placesToShow(final View view, final List<TagOnMap> tags) {
        final List<Position> places = new ArrayList<>();
        Position newest = null;
        for (final TagOnMap tag : tags) {
            if (tag.getNewest() == null) {
                continue;
            }
            places.add(tag.getNewest());
            places.addAll(tag.getPath());
            if (newest == null || tag.getNewest().getTime() > newest.getTime()) {
                newest = tag.getNewest();
            }
        }
        return view == View.NEWEST_POSITION && newest != null ? List.of(newest) : places;
    }
}
