package dev.wander.android.opentagviewer.widget;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.List;

import dev.wander.android.opentagviewer.widget.MapWidgetSettings.MapStyle;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * How a map is coloured, and what is readable on it.
 *
 * <p>Every look is the same OpenStreetMap tiles with a colour filter over them, so changing it
 * downloads nothing. The dark one is therefore an approximation, which the in-app map chose not to
 * ship (see {@code OsmMapProvider}). A white rectangle on a dark home screen is the worse of the
 * two here.
 *
 * <p>The numbers are held to by {@code MapLookTest}: every tag colour reaches 3:1 against what
 * these filters make of the map's own colours.
 */
@Getter
@AllArgsConstructor
enum MapLook {
    LIGHT(null, 0xFFF2EFE9, false, true),
    /**
     * Light turned to dark, and nearly all of the colour gone: the map's own oranges and yellows
     * become browns and olives on a dark ground, and look muddy beside the paths.
     */
    DARK(new float[]{
            -0.113f, -0.651f, -0.066f, 0, 228,
            -0.193f, -0.571f, -0.066f, 0, 228,
            -0.193f, -0.651f, 0.014f, 0, 228,
            0, 0, 0, 1, 0}, 0xFF1E1D1D, true, true),
    GREY(new float[]{
            0.181f, 0.608f, 0.061f, 0, 38,
            0.181f, 0.608f, 0.061f, 0, 38,
            0.181f, 0.608f, 0.061f, 0, 38,
            0, 0, 0, 1, 0}, 0xFFF1F1F1, false, true),
    MUTED(new float[]{
            0.397f, 0.275f, 0.028f, 0, 76,
            0.082f, 0.590f, 0.028f, 0, 76,
            0.082f, 0.275f, 0.343f, 0, 76,
            0, 0, 0, 1, 0}, 0xFFF4F3F1, false, true),
    PLAIN_LIGHT(null, 0xFFECEFF1, false, false),
    PLAIN_DARK(null, 0xFF1C2022, true, false);

    /** Dark enough for a light map. Neighbours differ most, because few people have eight tags. */
    private static final int[] ON_LIGHT = {
            0xFF0B50C4, 0xFFA8201A, 0xFF0F6628, 0xFF7B1FA2,
            0xFF8A3A00, 0xFF00606B, 0xFFAD1457, 0xFF263238};
    /** The same tags in the same order, light enough for a dark one. */
    private static final int[] ON_DARK = {
            0xFF8EB8FA, 0xFFFF9E94, 0xFF7BE08F, 0xFFD8A8FF,
            0xFFFFC266, 0xFF5CE1E6, 0xFFFF9ECF, 0xFFE3E3E3};

    /** How much of its colour the oldest part of a path keeps. */
    private static final float OLDEST = 0.45f;

    /** Android's 4 by 5 colour matrix, or null to leave the tiles as they are. */
    @Nullable
    private final float[] filter;
    /** What is drawn where there is no tile. */
    @ColorInt
    private final int paper;
    private final boolean dark;
    /** Whether there is a map at all. */
    private final boolean tiled;

    /**
     * The pictures a style needs: one, or a light and a dark one for a style that follows the
     * system. The home screen picks between those itself, because a theme change does not wake us.
     */
    static List<MapLook> of(final MapStyle style) {
        switch (style) {
            case STANDARD:
                return List.of(LIGHT);
            case DARK:
                return List.of(DARK);
            case GREY:
                return List.of(GREY);
            case MUTED:
                return List.of(MUTED);
            case NONE:
                return List.of(PLAIN_LIGHT, PLAIN_DARK);
            case SYSTEM:
            default:
                return List.of(LIGHT, DARK);
        }
    }

    /** The colour of the widget's nth tag. The ninth looks like the first. */
    @ColorInt
    int tagColour(final int index) {
        return tagColour(this.dark, index);
    }

    @ColorInt
    static int tagColour(final boolean onDark, final int index) {
        final int[] colours = onDark ? ON_DARK : ON_LIGHT;
        return colours[index % colours.length];
    }

    static int distinctTagColours() {
        return ON_LIGHT.length;
    }

    /** Goes around lines, letters and pins so they stand out from whatever is underneath. */
    @ColorInt
    int outline() {
        return this.dark ? 0xFF101314 : 0xFFFFFFFF;
    }

    /** A tag's colour at a point of its path, paler the older it is. */
    @ColorInt
    int faded(@ColorInt final int colour, final float recency) {
        // Mixed with the paper rather than made transparent: the pieces of a path overlap at
        // their ends, and there a see-through line shows a dot.
        final float share = OLDEST + (1 - OLDEST) * recency;
        int mixed = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) {
            final int from = (this.paper >> shift) & 0xFF;
            final int to = (colour >> shift) & 0xFF;
            mixed = (mixed << 8) | Math.round(from + (to - from) * share);
        }
        return mixed;
    }

    /** What this look makes of one of the map's own colours. The device does this per pixel. */
    @ColorInt
    int seen(@ColorInt final int colour) {
        if (this.filter == null) {
            return colour;
        }
        final float[] rgb = {(colour >> 16) & 0xFF, (colour >> 8) & 0xFF, colour & 0xFF};
        int out = 0xFF;
        for (int row = 0; row < 3; row++) {
            final int at = row * 5;
            final float value = this.filter[at] * rgb[0] + this.filter[at + 1] * rgb[1]
                    + this.filter[at + 2] * rgb[2] + this.filter[at + 4];
            out = (out << 8) | Math.max(0, Math.min(255, Math.round(value)));
        }
        return out;
    }
}
