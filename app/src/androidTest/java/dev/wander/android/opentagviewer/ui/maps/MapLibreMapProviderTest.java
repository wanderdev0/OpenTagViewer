package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.Shot;
import dev.wander.android.opentagviewer.ui.TestHostActivity;

/**
 * The real {@link MapLibreMapProvider}, drawing. Unlike Google Maps it needs no Play Services, so
 * it can run on the managed device - see issue #127 for why no other provider is tested.
 *
 * <p>The styles are in the APK, so nothing here depends on the tile server: without network the
 * map has no streets, and still has to have its pins.
 */
@RunWith(AndroidJUnit4.class)
public class MapLibreMapProviderTest {
    private static final int CONTAINER_ID = View.generateViewId();
    private static final long MAP_TIMEOUT_S = 30;

    private static final double LATITUDE = 40.7484;
    private static final double LONGITUDE = -73.9857;

    private static MapLibreMapProvider start(final ActivityScenario<TestHostActivity> scenario)
            throws InterruptedException {
        final MapLibreMapProvider provider = new MapLibreMapProvider();
        final CountDownLatch ready = new CountDownLatch(1);
        scenario.onActivity(activity -> {
            final FrameLayout container = new FrameLayout(activity);
            container.setId(CONTAINER_ID);
            activity.setContentView(container);
            provider.initialize(activity, CONTAINER_ID, map -> ready.countDown());
        });
        assertTrue("the map never became ready", ready.await(MAP_TIMEOUT_S, TimeUnit.SECONDS));
        return provider;
    }

    private static MapMarker marker(final String id, final float zIndex) {
        return MapMarker.builder().id(id).position(LATITUDE, LONGITUDE).zIndex(zIndex).build();
    }

    @After
    public void forgetWhatWasRecorded() {
        MapProviderFactory.tryAgain(getInstrumentation().getTargetContext(), MapProviderFactory.PROVIDER_MAPLIBRE);
    }

    /** Otherwise the next launch would take a map that works for one that crashed. */
    @Test
    public void theRecordOfTheStartIsGoneOnceTheMapHasDrawn() throws InterruptedException {
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            start(scenario);
            Eventually.check(() -> assertFalse("still recorded as starting",
                    MapLibreMapProvider.startGuard(getInstrumentation().getTargetContext(), "a later process")
                            .previousStartCrashed()));
        }
    }

    /** What the next launch finds after a crash, and what choosing the map again does about it. */
    @Test
    public void aStartThatNeverDrewOpensOpenStreetMapUntilMapLibreIsChosenAgain() {
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            scenario.onActivity(activity -> {
                MapLibreMapProvider.startGuard(activity, "an earlier process").started();

                assertEquals(MapProviderFactory.PROVIDER_OSM,
                        MapProviderFactory.effectiveProvider(activity, MapProviderFactory.PROVIDER_MAPLIBRE));
                assertTrue(MapProviderFactory.tryAgain(activity, MapProviderFactory.PROVIDER_MAPLIBRE));
                assertEquals(MapProviderFactory.PROVIDER_MAPLIBRE,
                        MapProviderFactory.effectiveProvider(activity, MapProviderFactory.PROVIDER_MAPLIBRE));
            });
        }
    }

    /** The position is saved with one provider and may be opened with another. */
    @Test
    public void aCameraPositionComesBackAsItWasGiven() throws InterruptedException {
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            final MapLibreMapProvider provider = start(scenario);
            scenario.onActivity(activity -> {
                provider.moveCamera(LATITUDE, LONGITUDE, 16f);

                final IMapProvider.CameraPosition position = provider.getCameraPosition();
                assertEquals(LATITUDE, position.getLatitude(), 1e-6);
                assertEquals(LONGITUDE, position.getLongitude(), 1e-6);
                assertEquals(16f, position.getZoom(), 1e-3);
            });
        }
    }

    /**
     * Going dark loads another style, and a style takes its layers with it. The tap is what says
     * the pin is really drawn: it asks the renderer what is at that point.
     */
    @Test
    public void theHighestPinTakesTheTapAndSurvivesAChangeOfTheme() throws InterruptedException {
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            final MapLibreMapProvider provider = start(scenario);
            final AtomicReference<String> tapped = new AtomicReference<>();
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
            tapThePinUntilItAnswers(provider, tapped, "upper");
            Shot.ofTheScreen("maplibre-light");

            scenario.onActivity(activity -> {
                provider.setMarkerZIndex("lower", 2f);
                provider.setMapStyle(IMapProvider.MapStyle.DARK);
            });
            tapped.set(null);
            tapThePinUntilItAnswers(provider, tapped, "lower");
            Shot.ofTheScreen("maplibre-dark");
        }
    }

    /** The camera is on the pin, so its point is the middle of the view and its body just above. */
    private static void tapThePinUntilItAnswers(final MapLibreMapProvider provider,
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
            SystemClock.sleep(400);
            assertEquals(expected, tapped.get());
        });
    }
}
