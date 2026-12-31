package dev.wander.android.opentagviewer.ui.maps;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Method;

import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;

/**
 * A tap on a tag in the widget, or on the left-behind notification, opens the map on that tag.
 *
 * <p>The notification always sent the tag along and the map never looked, so it opened wherever it
 * had been left.
 */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class OpeningTheMapOnATagTest {

    private final AMapWithTagsOnIt theMap = new AMapWithTagsOnIt();

    @After
    public void putItBack() {
        this.theMap.putItBack();
    }

    private void assertTheCameraEndsOnTag(final int seedIndex) {
        Eventually.check(() -> {
            final IMapProvider.CameraPosition camera = this.theMap.map().getCameraPosition();
            assertEquals(AMapWithTagsOnIt.LATITUDE + seedIndex * 0.001, camera.getLatitude(), 1e-6);
            assertEquals(AMapWithTagsOnIt.LONGITUDE + seedIndex * 0.001, camera.getLongitude(), 1e-6);
        });
    }

    @Test
    public void itOpensOnTheTagThatWasTapped() {
        this.theMap.seed("Wallet", "Keys", "Bag");
        this.theMap.openOn(this.theMap.tagIds().get(2));

        this.assertTheCameraEndsOnTag(2);
        Eventually.check(() -> assertTrue("no card is in the middle",
                this.theMap.howFarOffCentreTheNearestCardIs() < 40));
    }

    @Test
    public void aMapThatIsAlreadyOpenGoesThereToo() {
        this.theMap.seed("Wallet", "Keys", "Bag");
        this.theMap.openOn(this.theMap.tagIds().get(0));
        this.assertTheCameraEndsOnTag(0);

        this.theMap.scenario().onActivity(map -> map.startActivity(
                new Intent(map, MapsActivity.class)
                        .putExtra(MapsActivity.EXTRA_BEACON_ID, this.theMap.tagIds().get(1))
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)));

        this.assertTheCameraEndsOnTag(1);
    }

    /** Never seen when it was tapped, found while somebody is looking at something else. */
    @Test
    public void aTagWithoutAPositionDoesNotPullTheMapToItLater() {
        this.theMap.seed("Wallet", "Keys");
        final String keys = this.theMap.tagIds().get(1);
        final OpenTagViewerDatabase db = OpenTagViewerDatabase.getInstance(
                getInstrumentation().getTargetContext());
        db.getOpenHelper().getWritableDatabase().execSQL(
                "DELETE FROM LocationReport WHERE beacon_id = ?", new Object[]{keys});
        this.theMap.openOn(keys);
        Eventually.check(() -> assertEquals(1, this.theMap.cardNames().size()));
        final int moves = this.theMap.map().cameraMoves().size();

        // As the Bluetooth scan does when it hears the tag.
        this.theMap.scenario().onActivity(map -> {
            try {
                final Method heard = MapsActivity.class.getDeclaredMethod(
                        "onHeardHere", String.class, BeaconLocationReport.class);
                heard.setAccessible(true);
                heard.invoke(map, keys, BeaconLocationReport.builder()
                        .timestamp(System.currentTimeMillis()).publishedAt(System.currentTimeMillis())
                        .latitude(52.37).longitude(4.89).description("").build());
            } catch (final ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });

        Eventually.check(() -> assertEquals(2, this.theMap.cardNames().size()));
        assertEquals("the map jumped", moves, this.theMap.map().cameraMoves().size());
    }

    @Test
    public void aTagThatIsGoneOpensTheMapAsUsual() {
        this.theMap.seed("Wallet", "Keys");
        this.theMap.openOn("a tag that was removed");

        Eventually.check(() -> assertEquals(2, this.theMap.cardNames().size()));
    }
}
