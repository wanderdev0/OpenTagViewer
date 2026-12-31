package dev.wander.android.opentagviewer.widget;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.lifecycle.Lifecycle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.db.room.entity.UserBeaconOptions;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.python.PythonAppleAccount;
import dev.wander.android.opentagviewer.python.PythonAppleService;
import dev.wander.android.opentagviewer.ui.maps.AMapWithTagsOnIt;

/**
 * A home screen keeps the last picture it was given for as long as nobody gives it another. So a
 * tag that was removed has to be taken off it, whichever screen removed it.
 *
 * <p>With a widget bound through Android, read from the view a launcher shows.
 */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class WhatIsRemovedLeavesTheHomeScreenTest {

    private final Context context = getInstrumentation().getTargetContext();
    private final BeaconRepository beacons =
            new BeaconRepository(OpenTagViewerDatabase.getInstance(this.context));
    private final SeededTags tags = new SeededTags();
    private final AWidgetOnTheHomeScreen widget = new AWidgetOnTheHomeScreen();
    private final SomebodySignedIn login = new SomebodySignedIn();
    private final PaintedTiles tiles = new PaintedTiles();

    @Before
    public void aWidgetWithTwoTags() {
        this.login.signIn();
        AppDependencies.replaceMapTiles(this.tiles);
        this.tags.remove();
        this.tags.add("Keys", "Bicycle");
        this.widget.place();
        // Only these two, whatever else is on the device.
        new MapWidgetStore(this.context).saveSettings(this.widget.id(),
                MapWidgetSettings.builder().onlyTags(new HashSet<>(this.tags.ids())).build());
        MapWidgetTriggers.watchWhatIsShown(this.context);
        MapWidgets.drawWithItsMap(
                this.context, this.widget.id(), Tiles.Use.COMPLETE, () -> false);
        Eventually.check(() -> {
            assertTrue("the widget has no picture", this.widget.showsAPicture());
            assertEquals(Set.of("Keys", "Bicycle"), new HashSet<>(this.widget.names()));
        });
    }

    @After
    public void takeItOff() {
        new MapWidgetStore(this.context).forget(this.widget.id());
        this.widget.remove();
        this.tags.remove();
        AppDependencies.reset();
        this.login.putItBack();
    }

    @Test
    public void aRemovedTagIsGoneAndTheOtherStays() {
        this.beacons.removeBeacon(this.tags.ids().get(0), true).blockingAwait();

        Eventually.check(() -> assertEquals(List.of("Bicycle"), this.widget.names()));
    }

    @Test
    public void afterTheLastOneThereIsNothingToSee() {
        this.beacons.removeBeacons(this.tags.ids(), false).blockingAwait();

        Eventually.check(() -> {
            assertEquals(List.of(), this.widget.names());
            assertEquals(this.context.getString(R.string.map_widget_no_tags),
                    this.widget.status());
        });
    }

    /** What "erase all data" calls. The database itself is not erased: it is somebody's. */
    @Test
    public void afterAnEraseThePictureIsGoneAndSoIsTheChoiceOfTags() {
        // The tags are still in the database, so only the erase itself can clear this.
        MapWidgets.everythingWasErased(this.context);

        Eventually.check(() -> {
            assertEquals(List.of(), this.widget.names());
            assertEquals(this.context.getString(R.string.map_widget_no_tags),
                    this.widget.status());
        });
        final MapWidgetStore store = new MapWidgetStore(this.context);
        assertEquals(Set.of(), store.settings(this.widget.id()).getOnlyTags());
        assertEquals(Set.of(), store.tagsDrawn(this.widget.id()));
        assertNull(store.answeredAt(this.tags.ids().get(0)));
    }

    /** Through the store of the sign-in, which every way of signing out clears. */
    @Test
    public void afterSigningOutNothingIsLeftToSee() {
        this.login.signOut();

        Eventually.check(() -> {
            assertFalse("the picture is still there", this.widget.showsAPicture());
            assertEquals(List.of(), this.widget.names());
            assertEquals(this.context.getString(R.string.map_widget_sign_in),
                    this.widget.status());
        });
    }

    /** Restored by a refresh while an erase ran, after the screen had already let go of it. */
    @Test
    public void theAccountDoesNotOutliveTheSignIn() {
        PythonAppleService.setup(new PythonAppleAccount(null));
        this.login.signOut();

        Eventually.check(() -> assertNull(PythonAppleService.getInstance()));
    }

    /**
     * Leaving the app is how new positions usually come in, and somebody is about to look at them.
     * The map is downloaded for that, and Apple is not asked.
     */
    @Test
    public void leavingTheAppBringsInTheMapAndAsksAppleNothing() {
        final PaintedTiles fresh = new PaintedTiles();
        AppDependencies.replaceMapTiles(fresh);
        final SharedPreferences sent =
                this.context.getSharedPreferences(PhoneGate.FILE, Context.MODE_PRIVATE);
        sent.edit().clear().commit();
        final AMapWithTagsOnIt app = new AMapWithTagsOnIt();
        try {
            app.seed("Wallet").open();
            app.scenario().moveToState(Lifecycle.State.CREATED);

            Eventually.check(() -> assertTrue("nothing was downloaded", fresh.downloads() > 0));
            assertEquals(Map.of(), sent.getAll());
        } finally {
            app.putItBack();
        }
    }

    /**
     * A slow map server holds up the job that asks it and nobody else. A broadcast that waited for
     * it would be "not responding" to Android after ten seconds.
     */
    @Test
    public void drawingDoesNotWaitForADownload() throws Exception {
        final CountDownLatch downloading = new CountDownLatch(1);
        final CountDownLatch answered = new CountDownLatch(1);
        AppDependencies.replaceMapTiles(new PaintedTiles().withDownloadsThat(() -> {
            downloading.countDown();
            try {
                answered.await();
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        final Thread job = new Thread(() -> MapWidgets.drawWithItsMap(
                this.context, this.widget.id(), Tiles.Use.COMPLETE, () -> false));
        job.start();
        assertTrue(downloading.await(20, TimeUnit.SECONDS));

        final Thread broadcast = new Thread(() ->
                MapWidgets.draw(this.context, this.widget.id()));
        broadcast.start();
        broadcast.join(20_000);
        final boolean waited = broadcast.isAlive();

        answered.countDown();
        job.join();
        broadcast.join();
        assertFalse("drawing waited for the download", waited);
    }

    @Test
    public void aNewNameArrivesByItself() {
        this.beacons.storeUserBeaconOptions(UserBeaconOptions.builder()
                .beaconId(this.tags.ids().get(0)).lastUpdate(System.currentTimeMillis())
                .uiName("House keys").build()).blockingAwait();

        Eventually.check(() -> assertTrue(this.widget.names().contains("House keys")));
    }
}
