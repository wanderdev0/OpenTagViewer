package dev.wander.android.opentagviewer.ui.maps;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A map that kills the process while starting must not be started again on every launch.
 *
 * <p>A crash cannot be staged here and does not need to be: a process that died is a guard that was
 * started and never finished, and the next launch is a new guard reading the same store.
 */
public class SurvivingAMapThatCrashesOnStartTest {
    private static final String MAPLIBRE = MapProviderFactory.PROVIDER_MAPLIBRE;
    private static final String THIS_START = MapStartGuard.attemptFor(MAPLIBRE, 7, "13.9.0");

    private static final class Remembered implements MapStartGuard.Store {
        String value;

        @Override
        public String get() {
            return this.value;
        }

        @Override
        public void set(final String attempt) {
            this.value = attempt;
        }

        @Override
        public void clear() {
            this.value = null;
        }
    }

    private final Remembered disk = new Remembered();

    private int processes = 0;

    private MapStartGuard launch() {
        this.processes++;
        return this.anotherScreen();
    }

    /** Another map in the process of the last {@link #launch}. */
    private MapStartGuard anotherScreen() {
        return new MapStartGuard(this.disk, THIS_START, "process " + this.processes);
    }

    private String mapShownFor(final String provider) {
        return MapProviderFactory.unlessItCrashed(provider, this.launch());
    }

    @Test
    public void theFirstLaunchShowsTheChosenMap() {
        assertEquals(MAPLIBRE, this.mapShownFor(MAPLIBRE));
    }

    @Test
    public void afterACrashEveryLaunchShowsOpenStreetMap() {
        this.launch().started();

        assertEquals(MapProviderFactory.PROVIDER_OSM, this.mapShownFor(MAPLIBRE));
        assertEquals("one launch must not use the record up",
                MapProviderFactory.PROVIDER_OSM, this.mapShownFor(MAPLIBRE));
    }

    @Test
    public void aMapThatDrewIsShownAgain() {
        final MapStartGuard guard = this.launch();
        guard.started();
        guard.finished();

        assertEquals(MAPLIBRE, this.mapShownFor(MAPLIBRE));
    }

    /** Leaving the screen ends the start, whether or not the map had drawn. */
    @Test
    public void closingTheAppWhileTheMapLoadsIsNotACrash() {
        final MapStartGuard guard = this.launch();
        guard.started();
        guard.finished(); // onStop; Android then ends the process without another word

        assertFalse(this.launch().previousStartCrashed());
    }

    @Test
    public void aCrashAfterComingBackToAMapThatHadNotDrawnCounts() {
        final MapStartGuard guard = this.launch();
        guard.started();
        guard.finished(); // onStop
        guard.started(); // onStart

        assertTrue(this.launch().previousStartCrashed());
    }

    /** The history screen opens over the map, or closes: the new one starts before the old one stops. */
    @Test
    public void aScreenThatLeavesDoesNotRemoveTheRecordOfTheNextOne() {
        final MapStartGuard leaving = this.launch();
        leaving.started();

        final MapStartGuard next = this.anotherScreen();
        next.started();
        leaving.finished();
        assertTrue("the next one is still starting", this.launch().previousStartCrashed());

        next.finished();
        assertFalse(this.launch().previousStartCrashed());
    }

    /** The history screen opens before the map beneath it has drawn: that map is not a crashed one. */
    @Test
    public void aMapStillStartingInThisProcessHasNotCrashed() {
        this.launch().started();

        assertFalse(this.anotherScreen().previousStartCrashed());
        assertTrue("it still counts if the process dies now", this.launch().previousStartCrashed());
    }

    @Test
    public void choosingTheMapAgainTriesItAgain() {
        this.launch().started();

        assertTrue(this.launch().forget());
        assertEquals(MAPLIBRE, this.mapShownFor(MAPLIBRE));
        assertFalse("there was nothing left to forget", this.launch().forget());
    }

    @Test
    public void anUpdateOfTheAppOrOfTheLibraryTriesItAgain() {
        for (final String earlier : new String[]{
                MapStartGuard.attemptFor(MAPLIBRE, 6, "13.9.0"),
                MapStartGuard.attemptFor(MAPLIBRE, 7, "13.8.1")}) {
            new MapStartGuard(this.disk, earlier, "process 0").started();

            assertEquals(earlier, MAPLIBRE, this.mapShownFor(MAPLIBRE));
            assertNull("the old record should be gone", this.disk.value);
        }
    }

    /** Null is what somebody who never chose a map has. */
    @Test
    public void otherMapsAreNotAffected() {
        this.launch().started();

        for (final String provider : new String[]{MapProviderFactory.PROVIDER_GOOGLE,
                MapProviderFactory.PROVIDER_AMAP, MapProviderFactory.PROVIDER_OSM, null}) {
            assertEquals(provider, this.mapShownFor(provider));
        }
    }
}
