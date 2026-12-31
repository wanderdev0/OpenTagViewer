package dev.wander.android.opentagviewer.widget;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.widget.ImageView;

import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.Shot;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.MapStyle;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.Period;

/** The settings screen of a widget, driven. */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class MapWidgetSettingsScreenTest {

    private final Context context = getInstrumentation().getTargetContext();
    private final SeededTags tags = new SeededTags();
    private final AWidgetOnTheHomeScreen widget = new AWidgetOnTheHomeScreen();
    private final SomebodySignedIn login = new SomebodySignedIn();
    private ActivityScenario<MapWidgetSettingsActivity> scenario;

    @Before
    public void aWidgetIsBeingPlaced() {
        this.login.signIn();
        AppDependencies.replaceMapTiles(new PaintedTiles());
        this.tags.remove();
        this.tags.add("Keys", "Bicycle");
        this.widget.place();
        this.gate().edit().clear().commit();
        this.scenario = this.open(this.widget.id());
        Eventually.check(() -> assertTrue("no preview", this.preview() != null));
    }

    @After
    public void takeItOff() {
        if (this.scenario != null) {
            this.scenario.close();
        }
        new MapWidgetStore(this.context).forget(this.widget.id());
        this.widget.remove();
        this.tags.remove();
        AppDependencies.reset();
        this.login.putItBack();
    }

    private SharedPreferences gate() {
        return this.context.getSharedPreferences(PhoneGate.FILE, Context.MODE_PRIVATE);
    }

    private ActivityScenario<MapWidgetSettingsActivity> open(final int widgetId) {
        return ActivityScenario.launchActivityForResult(
                new Intent(this.context, MapWidgetSettingsActivity.class)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId));
    }

    private MapWidgetStore store() {
        return new MapWidgetStore(this.context);
    }

    /** The picture in the preview now, or null. */
    private Bitmap preview() {
        final Bitmap[] found = {null};
        this.scenario.onActivity(screen -> {
            for (final int id : new int[]{
                    R.id.map_widget_picture_day, R.id.map_widget_picture_night}) {
                final ImageView picture = screen.findViewById(id);
                if (picture != null && picture.getVisibility() == View.VISIBLE
                        && picture.getDrawable() instanceof BitmapDrawable) {
                    found[0] = ((BitmapDrawable) picture.getDrawable()).getBitmap();
                }
            }
        });
        return found[0];
    }

    private void choose(final int group, final int text) {
        onView(allOf(withText(text), isDescendantOfA(withId(group)))).perform(scrollTo(), click());
    }

    @Test
    public void whatIsChosenIsSaved() {
        this.choose(R.id.map_widget_settings_period, R.string.map_widget_period_week);
        this.choose(R.id.map_widget_settings_style, R.string.map_widget_style_dark);
        onView(withId(R.id.map_widget_settings_names)).perform(scrollTo(), click());
        onView(withId(R.id.map_widget_settings_tag_list)).perform(scrollTo(), click());
        onView(withId(R.id.map_widget_settings_save)).perform(click());

        assertEquals(Activity.RESULT_OK, this.scenario.getResult().getResultCode());
        assertEquals(this.widget.id(), this.scenario.getResult().getResultData()
                .getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0));
        final MapWidgetSettings saved = this.store().settings(this.widget.id());
        assertEquals(Period.WEEK, saved.getPeriod());
        assertEquals(MapStyle.DARK, saved.getMapStyle());
        assertTrue(saved.isNamesOnMap());
        assertFalse(saved.isTagList());
        assertNull("every tag, those added later included", saved.getOnlyTags());
        Eventually.check(() -> assertTrue("the widget was left empty",
                this.widget.showsAPicture()));
    }

    @Test
    public void cancelSavesNothingAndPlacesNothing() {
        this.choose(R.id.map_widget_settings_period, R.string.map_widget_period_week);
        onView(withId(R.id.map_widget_settings_cancel)).perform(click());

        assertEquals(Activity.RESULT_CANCELED, this.scenario.getResult().getResultCode());
        assertFalse(this.store().hasSettings(this.widget.id()));
    }

    @Test
    public void everyChoiceRedrawsThePreviewAndNoneAsksApple() {
        for (final int style : new int[]{R.string.map_widget_style_dark,
                R.string.map_widget_style_grey, R.string.map_widget_style_none}) {
            final Bitmap before = this.preview();
            this.choose(R.id.map_widget_settings_style, style);
            Eventually.check(() -> assertNotEquals(before, this.preview()));
        }
        assertTrue("a request was paid for", this.gate().getAll().isEmpty());
    }

    @Test
    public void tagsCanBeChosen() {
        onView(withId(R.id.map_widget_settings_all_tags)).perform(scrollTo(), click());
        // By its row as well: the preview names the tags too.
        final Matcher<View> keys = allOf(withId(R.id.map_widget_tag_chosen), withText("Keys"));
        Eventually.check(() -> onView(keys).check(matches(isChecked())));
        onView(keys).perform(scrollTo(), click());
        onView(withId(R.id.map_widget_settings_save)).perform(click());

        this.scenario.getResult();
        final MapWidgetSettings saved = this.store().settings(this.widget.id());
        assertFalse(saved.shows(this.tags.ids().get(0)));
        assertTrue(saved.shows(this.tags.ids().get(1)));
    }

    @Test
    public void theAutomaticRefreshSaysWhatItCosts() {
        Eventually.check(() -> onView(withId(R.id.map_widget_settings_cost))
                .check(matches(withText(R.string.map_widget_automatic_cost_none))));

        this.choose(R.id.map_widget_settings_automatic, R.string.map_widget_every_hour);
        final int perDay = 24 * new WidgetTags(this.context).all().size();
        final String expected = RequestEstimate.isMoreThanAllowed(perDay)
                ? this.context.getString(R.string.map_widget_automatic_cost_capped,
                        AppleRequestGate.MAX_PER_DAY_AUTOMATIC)
                : this.context.getString(R.string.map_widget_automatic_cost, perDay);
        Eventually.check(() -> onView(withId(R.id.map_widget_settings_cost))
                .perform(scrollTo()).check(matches(allOf(withText(expected), isDisplayed()))));
    }

    @Test
    public void aRebuiltScreenKeepsWhatWasChosen() {
        this.choose(R.id.map_widget_settings_period, R.string.map_widget_period_three_days);
        this.scenario.recreate();

        Eventually.check(() -> onView(allOf(withText(R.string.map_widget_period_three_days),
                isDescendantOfA(withId(R.id.map_widget_settings_period))))
                .check(matches(isChecked())));
    }

    @Test
    public void aPreviewThatDoesNotFitIntoMemoryIsNotTheEndOfTheScreen() {
        AppDependencies.replaceMapTiles(new PaintedTiles().thatDoNotFitIntoMemory());
        this.choose(R.id.map_widget_settings_style, R.string.map_widget_style_dark);
        this.choose(R.id.map_widget_settings_style, R.string.map_widget_style_none);

        onView(withId(R.id.map_widget_settings_save)).perform(click());
        assertEquals(Activity.RESULT_OK, this.scenario.getResult().getResultCode());
    }

    @Test
    public void somethingThatIsNotOurWidgetIsNotConfigured() {
        try (ActivityScenario<MapWidgetSettingsActivity> other = this.open(123_456)) {
            Eventually.check(() -> assertEquals(Lifecycle.State.DESTROYED, other.getState()));
        }
    }

    @Test
    public void whatItLooksLike() {
        final Activity[] screen = {null};
        this.scenario.onActivity(opened -> screen[0] = opened);
        Shot.of(screen[0], "map_widget_settings");
    }
}
