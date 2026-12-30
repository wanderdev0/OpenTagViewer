package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeNotNull;

import android.app.Activity;
import android.content.Context;
import android.util.AndroidRuntimeException;
import android.view.View;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import dev.wander.android.opentagviewer.DeviceStateGuard;
import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.Shot;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.repo.UserSettingsRepository;
import dev.wander.android.opentagviewer.db.repo.model.UserSettings;
import dev.wander.android.opentagviewer.ui.TestHostActivity;

/**
 * {@link AppleWebMapProvider} when there is no page to show, which needs no network. The page itself
 * is {@link AppleWebMapProviderLiveTest}.
 */
@RunWith(AndroidJUnit4.class)
public class AppleWebMapProviderTest {
    private static final int CONTAINER_ID = View.generateViewId();

    private static final double LATITUDE = 40.7484;
    private static final double LONGITUDE = -73.9857;

    private final Context context = getInstrumentation().getTargetContext();
    private final UserSettingsRepository settings =
            new UserSettingsRepository(UserSettingsDataStore.getInstance(this.context));
    private DeviceStateGuard deviceState;

    @Before
    public void chooseIosMaps() {
        this.deviceState = DeviceStateGuard.capture(this.context);
        final UserSettings chosen = this.settings.getUserSettings();
        chosen.setMapProvider(MapProviderFactory.PROVIDER_APPLE_WEB);
        this.settings.storeUserSettings(chosen).blockingAwait();
    }

    @After
    public void putTheSettingsBack() {
        this.deviceState.restore();
    }

    /** Whatever it is told to load, nothing answers there: the same as a phone without network. */
    private static final class OfflineWebView extends WebView {
        OfflineWebView(final Context context) {
            super(context);
        }

        @Override
        public void loadUrl(final String url) {
            super.loadUrl("https://localhost:1/");
        }
    }

    /** Returns what the app is handed as its map before {@code initialize} is even back. */
    private static IMapProvider start(final ActivityScenario<TestHostActivity> scenario,
                                      final Function<Context, WebView> webViews) {
        final AtomicReference<IMapProvider> handedOver = new AtomicReference<>();
        scenario.onActivity(activity -> {
            final FrameLayout container = new FrameLayout(activity);
            container.setId(CONTAINER_ID);
            activity.setContentView(container);
            new AppleWebMapProvider(webViews).initialize(activity, CONTAINER_ID, handedOver::set);
        });
        return handedOver.get();
    }

    @Test
    public void withoutAPageTheAppStillHasItsMapAndAMessageSaysWhy() throws InterruptedException {
        assumeNotNull("this device has no WebView", WebView.getCurrentWebViewPackage());
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            final IMapProvider provider = start(scenario, OfflineWebView::new);
            // The history screen loads its day from this callback.
            assertNotNull("the app was left waiting for the page", provider);

            final CountDownLatch moved = new CountDownLatch(1);
            scenario.onActivity(activity ->
                    provider.animateCamera(LATITUDE, LONGITUDE, 14f, moved::countDown));
            assertTrue("the end of the movement was never reported", moved.await(5, TimeUnit.SECONDS));
            scenario.onActivity(activity -> {
                assertEquals(LATITUDE, provider.getCameraPosition().getLatitude(), 1e-9);
                assertEquals(LONGITUDE, provider.getCameraPosition().getLongitude(), 1e-9);
                assertEquals(14f, provider.getCameraPosition().getZoom(), 0);
            });

            Eventually.check(() -> onView(withId(R.id.map_unavailable_reason)).check(matches(isDisplayed())));
        }
    }

    /** On the home screen, among everything else that is drawn there. */
    @Test
    public void anotherMapCanBeChosenWhereTheMapShouldHaveBeen() {
        assumeNotNull("this device has no WebView", WebView.getCurrentWebViewPackage());
        final AMapWithTagsOnIt home = new AMapWithTagsOnIt().seed("Bike");
        try {
            MapProviderFactory.replaceWith(() -> new AppleWebMapProvider(OfflineWebView::new));
            final ActivityScenario<MapsActivity> scenario = home.open();
            Eventually.check(() -> onView(withId(R.id.map_unavailable_reason)).check(matches(isDisplayed())));
            final Activity[] shown = {null};
            scenario.onActivity(activity -> shown[0] = activity);
            Shot.of(shown[0], "ios-maps-unavailable");

            onView(withId(R.id.map_unavailable_dropdown)).perform(click());
            onView(withText(R.string.map_provider_osm)).inRoot(isPlatformPopup()).perform(click());

            Eventually.check(() -> assertEquals(MapProviderFactory.PROVIDER_OSM,
                    this.settings.getUserSettings().getMapProvider()));
        } finally {
            home.putItBack();
        }
    }

    @Test
    public void withoutAWebViewTheAppGetsOpenStreetMap() {
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            final IMapProvider provider = start(scenario, context -> {
                throw new AndroidRuntimeException("No WebView installed");
            });

            assertTrue("got " + provider, provider instanceof OsmMapProvider);
            Eventually.check(() -> onView(withText(R.string.map_provider_apple_web_no_webview))
                    .check(matches(isDisplayed())));
        }
    }

    @Test
    public void theHomeScreenSaysThatTheWebViewIsMissing() {
        final AMapWithTagsOnIt home = new AMapWithTagsOnIt().seed("Bike");
        try {
            MapProviderFactory.replaceWith(() -> new AppleWebMapProvider(context -> {
                throw new AndroidRuntimeException("No WebView installed");
            }));
            final ActivityScenario<MapsActivity> scenario = home.open();
            Eventually.check(() -> onView(withText(R.string.map_provider_apple_web_no_webview))
                    .check(matches(isDisplayed())));
            Eventually.check(() -> scenario.onActivity(AppleWebMapProviderTest::assertInFrontOfTheMap));
            final Activity[] shown = {null};
            scenario.onActivity(activity -> shown[0] = activity);
            Shot.of(shown[0], "ios-maps-no-webview");
        } finally {
            home.putItBack();
        }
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
