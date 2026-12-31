package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.wander.android.opentagviewer.widget.MapWidgetSettings.MapStyle;

/**
 * Whether a path can be seen on the map it is drawn on, as numbers.
 *
 * <p>The map's own colours are those of OpenStreetMap's standard style, put through the same
 * filter the tiles are.
 */
public class MapLookTest {
    private static final double ENOUGH = 3.0;

    private static final Map<String, Integer> ON_THE_MAP = new LinkedHashMap<>();

    static {
        ON_THE_MAP.put("land", 0xFFF2EFE9);
        ON_THE_MAP.put("park", 0xFFC8FACC);
        ON_THE_MAP.put("wood", 0xFFADD19E);
        ON_THE_MAP.put("water", 0xFFAAD3DF);
        ON_THE_MAP.put("building", 0xFFD9D0C9);
        ON_THE_MAP.put("houses", 0xFFE0DFDF);
        ON_THE_MAP.put("street", 0xFFFFFFFF);
        ON_THE_MAP.put("motorway", 0xFFE892A2);
        ON_THE_MAP.put("trunk road", 0xFFF9B29C);
        ON_THE_MAP.put("main road", 0xFFFCD6A4);
        ON_THE_MAP.put("second road", 0xFFF7FABF);
        ON_THE_MAP.put("field", 0xFFEEF0D5);
        ON_THE_MAP.put("shops", 0xFFF2DAD9);
        ON_THE_MAP.put("industry", 0xFFEBDBE8);
    }

    private static double channel(final int value) {
        final double c = value / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double[] linear(final int colour) {
        return new double[]{channel((colour >> 16) & 0xFF), channel((colour >> 8) & 0xFF),
                channel(colour & 0xFF)};
    }

    private static double luminance(final int colour) {
        final double[] rgb = linear(colour);
        return 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2];
    }

    private static double contrast(final int one, final int other) {
        final double a = luminance(one);
        final double b = luminance(other);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    @Test
    public void everyTagColourStandsOutFromEverythingOnTheMap() {
        for (final MapLook look : MapLook.values()) {
            for (int tag = 0; tag < MapLook.distinctTagColours(); tag++) {
                for (final Map.Entry<String, Integer> ground : ON_THE_MAP.entrySet()) {
                    final int seen = look.isTiled() ? look.seen(ground.getValue()) : look.getPaper();
                    final double contrast = contrast(look.tagColour(tag), seen);
                    assertTrue(look + ", tag " + tag + " on " + ground.getKey() + ": " + contrast,
                            contrast >= ENOUGH);
                }
            }
        }
    }

    @Test
    public void theOutlineStandsOutFromTheLineItGoesAround() {
        for (final MapLook look : MapLook.values()) {
            for (int tag = 0; tag < MapLook.distinctTagColours(); tag++) {
                assertTrue(contrast(look.tagColour(tag), look.outline()) >= ENOUGH);
            }
        }
    }

    /** CIE76: 2 is just visible side by side, and these are thin lines apart from each other. */
    @Test
    public void noTwoTagColoursLookAlike() {
        for (final MapLook look : new MapLook[]{MapLook.LIGHT, MapLook.DARK}) {
            for (int one = 0; one < MapLook.distinctTagColours(); one++) {
                for (int other = one + 1; other < MapLook.distinctTagColours(); other++) {
                    final double apart = distance(look.tagColour(one), look.tagColour(other));
                    assertTrue(look + ": " + one + " and " + other + " are " + apart + " apart",
                            apart >= 18);
                }
            }
        }
    }

    private static double distance(final int one, final int other) {
        final double[] a = lab(one);
        final double[] b = lab(other);
        return Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2)
                + Math.pow(a[2] - b[2], 2));
    }

    private static double[] lab(final int colour) {
        final double[] rgb = linear(colour);
        final double x = f((0.4124 * rgb[0] + 0.3576 * rgb[1] + 0.1805 * rgb[2]) / 0.9505);
        final double y = f(0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]);
        final double z = f((0.0193 * rgb[0] + 0.1192 * rgb[1] + 0.9505 * rgb[2]) / 1.089);
        return new double[]{116 * y - 16, 500 * (x - y), 200 * (y - z)};
    }

    private static double f(final double t) {
        return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16.0 / 116;
    }

    @Test
    public void theOldestPartOfAPathIsPalerAndTheNewestIsTheColourItself() {
        for (final MapLook look : MapLook.values()) {
            final int colour = look.tagColour(0);
            assertEquals(colour, look.faded(colour, 1));
            final double old = contrast(look.faded(colour, 0), look.getPaper());
            assertTrue(old < contrast(colour, look.getPaper()));
            assertTrue(look + ": the oldest part cannot be seen, " + old, old > 1.5);
        }
    }

    @Test
    public void aStyleThatFollowsTheSystemHasALightAndADarkPicture() {
        for (final MapStyle style : new MapStyle[]{MapStyle.SYSTEM, MapStyle.NONE}) {
            final List<MapLook> looks = MapLook.of(style);
            assertEquals(2, looks.size());
            assertTrue(!looks.get(0).isDark() && looks.get(1).isDark());
        }
        for (final MapStyle style : new MapStyle[]{
                MapStyle.STANDARD, MapStyle.DARK, MapStyle.GREY, MapStyle.MUTED}) {
            assertEquals(1, MapLook.of(style).size());
        }
    }
}
