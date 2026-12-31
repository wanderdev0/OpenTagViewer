package dev.wander.android.opentagviewer.widget;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.util.SizeF;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.RemoteViews;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.MediumTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.Shot;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.MapStyle;

/**
 * The widget as a home screen inflates it, by day and by night, small and large.
 *
 * <p>Through {@code RemoteViews.apply}, which refuses the views and methods a widget may not use.
 */
@MediumTest
@RunWith(AndroidJUnit4.class)
public class MapWidgetLayoutTest {
    private static final SizeF SMALL = new SizeF(110, 110);
    private static final SizeF LARGE = new SizeF(380, 300);

    private final Context context = getInstrumentation().getTargetContext();
    private final PaintedTiles tiles = new PaintedTiles();
    private final SeededTags tags = new SeededTags();
    private final SomebodySignedIn login = new SomebodySignedIn();

    @Before
    public void seed() {
        this.login.signIn();
        AppDependencies.replaceMapTiles(this.tiles);
        this.tags.remove();
        this.tags.add("Keys", "Bicycle", "Backpack", "Suitcase", "Umbrella", "Camera", "Wallet",
                "Jacket");
    }

    @After
    public void putItBack() {
        this.tags.remove();
        AppDependencies.reset();
        this.login.putItBack();
    }

    private Context homeScreen(final boolean night) {
        final Configuration configuration =
                new Configuration(this.context.getResources().getConfiguration());
        configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        // The platform's theme and not ours, as on a home screen.
        final Context home = this.context.createConfigurationContext(configuration);
        home.setTheme(android.R.style.Theme_DeviceDefault);
        return home;
    }

    private View show(final MapStyle style, final SizeF size, final boolean night) {
        return this.show(MapWidgetSettings.builder().mapStyle(style).namesOnMap(true).build(),
                size, night);
    }

    private View show(final MapWidgetSettings settings, final SizeF size, final boolean night) {
        final MapWidgetDrawing drawing = new MapWidgetDrawing(this.context, 1, settings);
        drawing.bringInTheMap(List.of(size), Tiles.Use.COMPLETE, () -> false);
        final MapWidgetDrawing.Drawn drawn = drawing.draw(List.of(size), 0L, 1);
        final View[] widget = {null};
        getInstrumentation().runOnMainSync(() -> {
            final Context home = this.homeScreen(night);
            final FrameLayout cell = new FrameLayout(home);
            widget[0] = drawn.getViews().apply(home, cell);
            cell.addView(widget[0]);
            final float density = home.getResources().getDisplayMetrics().density;
            cell.measure(exactly(size.getWidth() * density), exactly(size.getHeight() * density));
            cell.layout(0, 0, cell.getMeasuredWidth(), cell.getMeasuredHeight());
        });
        return widget[0];
    }

    private static int exactly(final float pixels) {
        return View.MeasureSpec.makeMeasureSpec(Math.round(pixels), View.MeasureSpec.EXACTLY);
    }

    private interface Check {
        void of(View widget, String what, boolean night);
    }

    private void inEveryShape(final Check check) {
        for (final MapStyle style : MapStyle.values()) {
            for (final SizeF size : new SizeF[]{SMALL, LARGE}) {
                for (final boolean night : new boolean[]{false, true}) {
                    check.of(this.show(style, size, night),
                            style + " " + size + (night ? " by night" : " by day"), night);
                }
            }
        }
    }

    private static ImageView shownPicture(final View widget) {
        final ImageView day = widget.findViewById(R.id.map_widget_picture_day);
        final ImageView night = widget.findViewById(R.id.map_widget_picture_night);
        assertTrue("both pictures or none", (day.getVisibility() == View.VISIBLE)
                != (night.getVisibility() == View.VISIBLE));
        return day.getVisibility() == View.VISIBLE ? day : night;
    }

    private static Bitmap bitmapOf(final ImageView view) {
        assertTrue("no picture", view.getDrawable() instanceof BitmapDrawable);
        return ((BitmapDrawable) view.getDrawable()).getBitmap();
    }

    @Test
    public void everyShapeShowsOnePictureThatFillsTheMap() {
        this.inEveryShape((widget, what, night) -> {
            final ImageView picture = shownPicture(widget);
            assertNotNull(what, bitmapOf(picture));
            assertTrue(what + ": no room for the map", picture.getHeight() > 0);
            final float drawn = (float) bitmapOf(picture).getWidth() / bitmapOf(picture).getHeight();
            final float shown = (float) picture.getWidth() / picture.getHeight();
            assertEquals(what + ": the picture is stretched", shown, drawn, shown * 0.04);
        });
    }

    @Test
    public void followingTheSystemIsLightByDayAndDarkByNight() {
        for (final MapStyle style : new MapStyle[]{MapStyle.SYSTEM, MapStyle.NONE}) {
            final Bitmap day = bitmapOf(shownPicture(this.show(style, LARGE, false)));
            final Bitmap night = bitmapOf(shownPicture(this.show(style, LARGE, true)));

            assertTrue(style + " by day", ColorUtils.calculateLuminance(corner(day)) > 0.5);
            assertTrue(style + " by night", ColorUtils.calculateLuminance(corner(night)) < 0.2);
        }
    }

    /** Bottom left, which nothing is drawn over. */
    private static int corner(final Bitmap picture) {
        return picture.getPixel(2, picture.getHeight() - 3) | 0xFF000000;
    }

    @Test
    public void theButtonsAreLargeEnoughToTapAndSayWhatTheyDo() {
        this.inEveryShape((widget, what, night) -> {
            final float density = this.context.getResources().getDisplayMetrics().density;
            for (final int id : new int[]{R.id.map_widget_refresh, R.id.map_widget_settings}) {
                final ImageButton button = widget.findViewById(id);
                assertTrue(what, button.getWidth() >= 40 * density
                        && button.getHeight() >= 40 * density);
                assertFalse(what, button.getContentDescription().toString().isEmpty());
                assertTrue(what + ": cannot be tapped", button.hasOnClickListeners());
            }
            assertTrue(widget.findViewById(R.id.map_widget_map).hasOnClickListeners());
        });
    }

    @Test
    public void theTextIsReadableAndFits() {
        this.inEveryShape((widget, what, night) -> {
            final int panel = ((ColorDrawable) widget.findViewById(R.id.map_widget_panel)
                    .getBackground()).getColor();
            final List<View> texts = new ArrayList<>();
            texts.add(widget.findViewById(R.id.map_widget_status));
            AWidgetOnTheHomeScreen.collect(widget, R.id.map_widget_entry_name, texts);
            AWidgetOnTheHomeScreen.collect(widget, R.id.map_widget_entry_time, texts);
            for (final View each : texts) {
                final TextView text = (TextView) each;
                if (!text.isShown() && text.getVisibility() != View.VISIBLE) {
                    continue;
                }
                final double contrast =
                        ColorUtils.calculateContrast(text.getCurrentTextColor(), panel);
                assertTrue(what + ": " + contrast, contrast >= 4.5);
                assertTrue(what + ": \"" + text.getText() + "\" is cut off",
                        text.getLayout() == null || text.getLayout().getHeight() <= text.getHeight());
            }
        });
    }

    @Test
    public void aWidgetNamesTheTagsItHasRoomForAndCountsTheRest() {
        // Four places, and eight tags at least.
        final View widget = this.show(MapStyle.SYSTEM, new SizeF(250, 220), false);
        final List<View> names = new ArrayList<>();
        AWidgetOnTheHomeScreen.collect(widget, R.id.map_widget_entry_name, names);

        final int places = names.size();
        assertEquals(4, places);
        final int others = new WidgetTags(this.context).all().size() - (places - 1);
        assertEquals("+" + others, ((TextView) names.get(places - 1)).getText().toString());

        final List<View> entries = new ArrayList<>();
        AWidgetOnTheHomeScreen.collect(widget, R.id.map_widget_entry, entries);
        for (final View entry : entries) {
            assertTrue("a tag that cannot be tapped", entry.hasOnClickListeners());
        }
    }

    @Test
    public void withoutTheListTheMapGetsItsRoomAndTheLastUpdateStays() {
        for (final MapStyle style : new MapStyle[]{MapStyle.SYSTEM, MapStyle.DARK}) {
            final View listed = this.show(style, LARGE, false);
            final View widget = this.show(MapWidgetSettings.builder().mapStyle(style)
                    .tagList(false).build(), LARGE, false);

            final List<View> names = new ArrayList<>();
            AWidgetOnTheHomeScreen.collect(widget, R.id.map_widget_entry_name, names);
            assertEquals(style + ": tags are still listed", List.of(), names);

            final TextView status = widget.findViewById(R.id.map_widget_status);
            assertTrue(style + ": no status line",
                    status.getVisibility() == View.VISIBLE && status.getHeight() > 0);
            assertEquals(((TextView) listed.findViewById(R.id.map_widget_status))
                    .getText().toString(), status.getText().toString());

            final ImageView picture = shownPicture(widget);
            assertTrue(style + ": the map got nothing",
                    picture.getHeight() > shownPicture(listed).getHeight());
            assertEquals(style + ": there is a gap", widget.getHeight(),
                    picture.getHeight() + widget.findViewById(R.id.map_widget_panel).getHeight());
            final float shown = (float) picture.getWidth() / picture.getHeight();
            assertEquals(style + ": the picture is stretched", shown,
                    (float) bitmapOf(picture).getWidth() / bitmapOf(picture).getHeight(),
                    shown * 0.04);
            Shot.ofTheWindowOf(widget, "map_widget_" + style + "-without-list");
        }
    }

    /**
     * What goes up first when a tag is removed, over a widget that shows it. A launcher applies it to
     * the views it has, so what it does not mention stays.
     *
     * <p>On views of its own and not on a bound widget: there, a redraw that began before can
     * finish after, which the app's own path discards and a test that skips that path does not.
     */
    @Test
    public void theBlankWidgetTakesThePictureAndTheNamesAway() {
        for (final MapStyle style : new MapStyle[]{MapStyle.SYSTEM, MapStyle.DARK}) {
            final View widget = this.show(style, LARGE, false);
            bitmapOf(shownPicture(widget));
            final RemoteViews blank = new MapWidgetDrawing(this.context, 1,
                    MapWidgetSettings.builder().mapStyle(style).build())
                    .blank(R.string.map_widget_updating);
            getInstrumentation().runOnMainSync(() -> blank.reapply(this.homeScreen(false), widget));

            assertFalse(style + ": the picture is still there",
                    shownPicture(widget).getDrawable() instanceof BitmapDrawable);
            final List<View> names = new ArrayList<>();
            AWidgetOnTheHomeScreen.collect(widget, R.id.map_widget_entry_name, names);
            assertEquals(style + ": names are still there", List.of(), names);
        }
    }

    @Test
    public void signedOutItShowsNoPictureNoNameAndNoTime() {
        this.login.signOut();
        final View widget = this.show(MapStyle.SYSTEM, LARGE, false);

        for (final int id : new int[]{
                R.id.map_widget_picture_day, R.id.map_widget_picture_night}) {
            assertFalse(((ImageView) widget.findViewById(id)).getDrawable()
                    instanceof BitmapDrawable);
        }
        final List<View> names = new ArrayList<>();
        AWidgetOnTheHomeScreen.collect(widget, R.id.map_widget_entry_name, names);
        assertEquals(List.of(), names);
        assertEquals(this.context.getString(R.string.map_widget_sign_in),
                ((TextView) widget.findViewById(R.id.map_widget_status)).getText().toString());
    }

    @Test
    public void whatItLooksLike() {
        for (final MapStyle style : MapStyle.values()) {
            for (final boolean night : new boolean[]{false, true}) {
                final View widget = this.show(style, LARGE, night);
                Shot.ofTheWindowOf(widget, "map_widget_" + style + (night ? "-dark" : "-light"));
            }
        }
    }

    /** Drawing into a software canvas is what a launcher's preview does, and what a crash shows. */
    @Test
    public void itDraws() {
        this.inEveryShape((widget, what, night) -> {
            final Bitmap drawn = Bitmap.createBitmap(
                    widget.getWidth(), widget.getHeight(), Bitmap.Config.ARGB_8888);
            getInstrumentation().runOnMainSync(() -> widget.draw(new Canvas(drawn)));
            assertTrue(what + " drew nothing",
                    Color.alpha(drawn.getPixel(widget.getWidth() / 2, widget.getHeight() / 3)) > 0);
        });
    }
}
