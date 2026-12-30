package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.Shot;
import dev.wander.android.opentagviewer.ui.TestHostActivity;

/**
 * The real {@link AppleWebMapProvider} against the real page. Skipped unless asked for, because it
 * loads somebody else's website, and a change there is not a fault in whatever is being tested:
 *
 * <pre>
 * ./gradlew :app:testEmulatorDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.appleWebMapLiveTests=true \
 *     -Pandroid.testInstrumentationRunnerArguments.class=dev.wander.android.opentagviewer.ui.maps.AppleWebMapProviderLiveTest
 * </pre>
 */
@RunWith(AndroidJUnit4.class)
public class AppleWebMapProviderLiveTest {
    private static final String LIVE_TESTS_ARG = "appleWebMapLiveTests";
    private static final int CONTAINER_ID = View.generateViewId();
    private static final long PAGE_TIMEOUT_MS = 90_000;

    private static final double LATITUDE = 40.7484;
    private static final double LONGITUDE = -73.9857;

    @Before
    public void onlyWhenAskedFor() {
        assumeTrue("Skipped: pass " + LIVE_TESTS_ARG + "=true to run this against maps.apple.com",
                Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString(LIVE_TESTS_ARG)));
    }

    @Test
    public void theHighestPinTakesTheTapInLightAndDark() {
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            final AppleWebMapProvider provider = new AppleWebMapProvider();
            final AtomicReference<String> tapped = new AtomicReference<>();
            scenario.onActivity(activity -> {
                final FrameLayout container = new FrameLayout(activity);
                container.setId(CONTAINER_ID);
                activity.setContentView(container);
                provider.initialize(activity, CONTAINER_ID, null);
            });

            scenario.onActivity(activity -> {
                provider.setOnMarkerClickListener(id -> {
                    tapped.set(id);
                    return true;
                });
                provider.setMapStyle(IMapProvider.MapStyle.LIGHT);
                provider.moveCamera(LATITUDE, LONGITUDE, 16f);
                provider.addPolyline(MapPolyline.builder().id("line").width(16f).color(0xFF0B57D0)
                        .points(Arrays.asList(
                                new MapPolyline.LatLng(LATITUDE, LONGITUDE),
                                new MapPolyline.LatLng(LATITUDE + 0.003, LONGITUDE + 0.002)))
                        .build());
                provider.addMarker(marker("upper", 1f));
                provider.addMarker(marker("lower", 0f));
            });
            final long deadline = SystemClock.uptimeMillis() + PAGE_TIMEOUT_MS;
            while (!provider.hasPage() && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(200);
            }
            assertTrue("the page never handed over its map", provider.hasPage());
            // The page moves its map once it has finished starting; the app's camera has to survive it.
            SystemClock.sleep(5000);
            scenario.onActivity(activity -> {
                assertEquals(LATITUDE, provider.getCameraPosition().getLatitude(), 1e-5);
                assertEquals(16f, provider.getCameraPosition().getZoom(), 1e-2);
            });
            tapThePinUntilItAnswers(provider, tapped, "upper");
            Shot.ofTheScreen("apple-web-light");

            scenario.onActivity(activity -> {
                assertEquals(LATITUDE, provider.getCameraPosition().getLatitude(), 1e-5);
                assertEquals(LONGITUDE, provider.getCameraPosition().getLongitude(), 1e-5);
                assertEquals(16f, provider.getCameraPosition().getZoom(), 1e-2);
                provider.setMarkerZIndex("lower", 2f);
                provider.setMapStyle(IMapProvider.MapStyle.DARK);
            });
            tapped.set(null);
            tapThePinUntilItAnswers(provider, tapped, "lower");
            Shot.ofTheScreen("apple-web-dark");
        }
    }

    private static MapMarker marker(final String id, final float zIndex) {
        return MapMarker.builder().id(id).position(LATITUDE, LONGITUDE).zIndex(zIndex).build();
    }

    /** The camera is on the pin, so its point is the middle of the view and its body just above. */
    private static void tapThePinUntilItAnswers(final AppleWebMapProvider provider,
                                                final AtomicReference<String> tapped,
                                                final String expected) {
        Eventually.check(() -> {
            getInstrumentation().runOnMainSync(() -> {
                // Two tries close together can be a double tap, which zooms the pin away.
                provider.moveCamera(LATITUDE, LONGITUDE, 16f);
                final View map = provider.getMapView();
                final float x = map.getWidth() / 2f;
                final float y = map.getHeight() / 2f
                        - 20 * map.getResources().getDisplayMetrics().density;
                final long now = SystemClock.uptimeMillis();
                for (final int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                    final MotionEvent event = MotionEvent.obtain(now, now, action, x, y, 0);
                    map.dispatchTouchEvent(event);
                    event.recycle();
                }
            });
            // Longer than a double tap, or the next try would be the second half of one.
            SystemClock.sleep(600);
            assertEquals(expected, tapped.get());
        });
    }
}
