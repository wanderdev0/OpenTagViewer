package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.osmdroid.views.MapView;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.Shot;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.repo.UserSettingsRepository;
import dev.wander.android.opentagviewer.db.repo.model.UserSettings;

/** The launch after MapLibre took the app down: the home screen has to open, with another map. */
@RunWith(AndroidJUnit4.class)
public class TheHomeScreenAfterAMapCrashedTest {
    private final Context context = getInstrumentation().getTargetContext();
    private final UserSettingsRepository settings =
            new UserSettingsRepository(UserSettingsDataStore.getInstance(this.context));
    private final AMapWithTagsOnIt home = new AMapWithTagsOnIt();

    @Before
    public void leaveBehindWhatACrashDoes() {
        this.home.seed("Bike");
        // The real maps, because which one opens is the question.
        MapProviderFactory.reset();
        final UserSettings chosen = this.settings.getUserSettings();
        chosen.setMapProvider(MapProviderFactory.PROVIDER_MAPLIBRE);
        this.settings.storeUserSettings(chosen).blockingAwait();
        MapLibreMapProvider.startGuard(this.context, "an earlier process").started();
    }

    @After
    public void putItBack() {
        MapProviderFactory.tryAgain(this.context, MapProviderFactory.PROVIDER_MAPLIBRE);
        this.home.putItBack();
    }

    @Test
    public void itOpensWithOpenStreetMapAndSaysWhy() {
        final ActivityScenario<MapsActivity> scenario = this.home.open();

        Eventually.check(() -> onView(withText(R.string.map_provider_crashed)).check(matches(isDisplayed())));
        Eventually.check(() -> scenario.onActivity(TheHomeScreenAfterAMapCrashedTest::assertInFrontOfTheMap));
        final Activity[] shown = {null};
        scenario.onActivity(activity -> {
            assertTrue(((ViewGroup) activity.findViewById(R.id.map)).getChildAt(0) instanceof MapView);
            shown[0] = activity;
        });
        Shot.of(shown[0], "maplibre-crashed");
        assertEquals("the choice itself must stay", MapProviderFactory.PROVIDER_MAPLIBRE,
                this.settings.getUserSettings().getMapProvider());
    }

    /** A message bar is a neighbour of the whole screen, and one that lies lower is drawn behind it. */
    private static void assertInFrontOfTheMap(final MapsActivity activity) {
        final View screen = activity.findViewById(R.id.map_container);
        View bar = activity.findViewById(com.google.android.material.R.id.snackbar_text);
        while (bar.getParent() != screen.getParent()) {
            bar = (View) bar.getParent();
        }
        assertTrue("the message is behind the map", bar.getZ() > screen.getZ());
        assertEquals("still fading in", 1f, bar.getAlpha(), 0);
    }
}
