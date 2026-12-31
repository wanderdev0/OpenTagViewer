package dev.wander.android.opentagviewer.widget;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.content.Context;
import android.os.Bundle;
import android.util.SizeF;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dev.wander.android.opentagviewer.DeviceStateGuard;
import dev.wander.android.opentagviewer.anisette.FakeAnisetteSource;
import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.datastore.UserAuthDataStore;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.repo.UserAuthRepository;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.python.PythonAppleService;
import dev.wander.android.opentagviewer.util.android.AppCryptographyUtil;
import dev.wander.android.opentagviewer.util.rx.RefreshPolicy;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Trigger;
import dev.wander.android.opentagviewer.widget.RefreshRun.Outcome;

/**
 * The whole way from a tap to Apple, with everything real but Apple.
 *
 * <p>The stored sign-in is restored by the app's own {@code getAccount}, the tags come out of the
 * database, the request crosses the bridge and leaves through the pinned FindMy.py - to a server on
 * this device that counts. {@code RefreshRunTest} and {@code test_widget_report_limits.py} each
 * test one half; this is that the halves fit.
 */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class AWidgetRefreshAsksAppleOnlyThisMuchTest {
    private static final int WIDGET = 987_001;
    /** The Sydney Opera House, a long way from {@link SeededTags}. */
    private static final double SEEN_LATITUDE = -33.8568;
    private static final double SEEN_LONGITUDE = 151.2153;

    private static final String A_LOGIN = "{\"type\": \"account\","
            + " \"ids\": {\"uid\": \"" + FakeAnisetteSource.UID + "\","
            + " \"devid\": \"" + FakeAnisetteSource.DEVID + "\"},"
            + " \"account\": {\"username\": \"someone@example.com\", \"password\": \"a password\","
            + " \"info\": null},"
            + " \"login\": {\"state\": 3, \"data\": {\"dsid\": \"1\", \"adsid\": \"a\","
            + " \"mobileme_data\": {\"tokens\": {\"searchPartyToken\": \"t\"}}}},"
            + " \"anisette\": {\"type\": \"aniRemote\", \"url\": \"http://127.0.0.1:9\"}}";

    private final Context context = getInstrumentation().getTargetContext();
    private final SeededTags tags = new SeededTags();
    private final MapWidgetStore store = new MapWidgetStore(this.context);
    private DeviceStateGuard guard;
    private FakeFindMyServer apple;
    private FakeAnisetteSource anisette;
    private PyObject accountClass;
    private PyObject realReports;
    private PyObject realSignIn;

    @Before
    public void aSignedInPhoneWithTwoTags() throws Exception {
        this.guard = DeviceStateGuard.capture(this.context);
        PythonAppleService.forget();
        RefreshPolicy.resetShared();
        this.forgetWhatWasSent();

        new UserAuthRepository(
                UserAuthDataStore.getInstance(this.context), new AppCryptographyUtil())
                .storeUserAuth(A_LOGIN.getBytes(StandardCharsets.UTF_8)).blockingAwait();
        this.anisette = FakeAnisetteSource.ready();
        this.anisette.recordSessionProvenance(true);
        AppDependencies.replaceAnisette(settings -> this.anisette);
        AppDependencies.replaceMapTiles(new PaintedTiles());

        this.tags.remove();
        this.tags.add("Keys", "Bicycle");
        this.store.saveSettings(WIDGET, MapWidgetSettings.builder()
                .onlyTags(new HashSet<>(this.tags.ids())).build());

        this.apple = new FakeFindMyServer();
        if (!Python.isStarted()) {
            Python.start(new AndroidPlatform(this.context));
        }
        this.accountClass = Python.getInstance()
                .getModule("findmy.reports.account").get("AsyncAppleAccount");
        assertNotNull(this.accountClass);
        this.realReports = this.accountClass.get("_ENDPOINT_REPORTS_FETCH");
        this.realSignIn = this.accountClass.get("_ENDPOINT_GSA");
        this.accountClass.put("_ENDPOINT_REPORTS_FETCH",
                this.apple.address(FakeFindMyServer.REPORTS));
        this.accountClass.put("_ENDPOINT_GSA", this.apple.address(FakeFindMyServer.SIGN_IN));
        this.appleHasSeenBoth();
    }

    @After
    public void putItAllBack() throws Exception {
        try {
            PythonAppleService.forget();
            if (this.accountClass != null) {
                this.accountClass.put("_ENDPOINT_REPORTS_FETCH", this.realReports);
                this.accountClass.put("_ENDPOINT_GSA", this.realSignIn);
            }
            if (this.apple != null) {
                this.apple.close();
            }
            this.tags.remove();
            this.store.forget(WIDGET);
            this.forgetWhatWasSent();
            RefreshPolicy.resetShared();
            AppDependencies.reset();
        } finally {
            this.guard.restore();
        }
    }

    /**
     * Each tag was seen ten minutes ago, where nothing was seeded. Encrypted to the tag, so the
     * answer is one Apple could give and the way it is read is the real one.
     */
    private void appleHasSeenBoth() throws JSONException {
        for (final String id : this.tags.ids()) {
            final String report = Python.getInstance().getModule("find_my_report_double").callAttr(
                    "aReportFor", OpenTagViewerDatabase.getInstance(this.context).ownedBeaconDao()
                            .getById(id).accessoryJson,
                    System.currentTimeMillis() - 10 * 60_000L, SEEN_LATITUDE, SEEN_LONGITUDE)
                    .toString();
            this.apple.holds(new JSONObject(report).getString("id"), report);
        }
    }

    private void forgetWhatWasSent() {
        this.context.getSharedPreferences(PhoneGate.FILE, Context.MODE_PRIVATE)
                .edit().clear().commit();
    }

    private Outcome tap() {
        return new MapWidgetRefresh(this.context, () -> false).run(Trigger.MANUAL, WIDGET)
                .getOutcome();
    }

    private void assertSent(final int requests) {
        assertEquals("report requests", requests, this.apple.reportRequests());
        assertEquals("anything else, a sign-in above all", 0, this.apple.everythingElse());
    }

    @Test
    public void aTapIsOneRequestATagAndASecondTapIsNone() {
        assertEquals(Outcome.UPDATED, this.tap());
        this.assertSent(2);
        final Map<String, BeaconLocationReport> newest = new BeaconRepository(
                OpenTagViewerDatabase.getInstance(this.context)).getLastLocationsForAll()
                .blockingFirst();
        for (final String id : this.tags.ids()) {
            assertEquals("the position Apple sent was not stored", SEEN_LATITUDE,
                    newest.get(id).getLatitude(), 1e-6);
            assertNotNull("what Apple said was not noted", this.store.answeredAt(id));
            assertNotNull("the search was not recorded", OpenTagViewerDatabase
                    .getInstance(this.context).ownedBeaconDao().getById(id).lastScanAt);
        }

        assertEquals(Outcome.WAIT, this.tap());
        this.assertSent(2);
    }

    /**
     * Apple answers properly that it has nothing. The search then goes on through the keys of the
     * last seven days, which are three requests a tag. {@code test_widget_report_limits.py} has
     * the same numbers.
     */
    @Test
    public void tagsAppleHasNothingAboutAreThreeRequestsEachAndNoMore() {
        this.apple.answering(200, "{\"acsnLocations\": {\"statusCode\": \"200\","
                + " \"locationPayload\": []}}");

        assertEquals(Outcome.UPDATED, this.tap());
        this.assertSent(6);
    }

    @Test
    public void aRefusedSessionIsOneRequestAndNoSignIn() {
        this.apple.answering(401, "");

        assertEquals(Outcome.SESSION_ENDED, this.tap());
        assertEquals(Outcome.SESSION_ENDED, this.tap());
        this.assertSent(1);
    }

    @Test
    public void tooManyRequestsIsOneRequest() {
        this.apple.answering(429, "<html>no</html>");

        assertEquals(Outcome.PAUSED, this.tap());
        assertEquals(Outcome.PAUSED, this.tap());
        this.assertSent(1);
    }

    @Test
    public void aServerInTroubleIsOneRequest() {
        this.apple.answering(503, "<html>no</html>");

        assertEquals(Outcome.PAUSED, this.tap());
        this.assertSent(1);
    }

    @Test
    public void anEmptyAnswerIsAskedForAgainTwice() {
        this.apple.answering(200, "");

        assertEquals(Outcome.PAUSED, this.tap());
        this.assertSent(3);
    }

    @Test
    public void anotherMachineIsNoRequest() {
        this.anisette = FakeAnisetteSource.unavailableAfterLocalSession("gone");
        this.anisette.recordSessionProvenance(true);

        assertEquals(Outcome.NEEDS_THE_APP, this.tap());
        this.assertSent(0);
    }

    @Test
    public void signedOutIsNoRequest() {
        new UserAuthRepository(
                UserAuthDataStore.getInstance(this.context), new AppCryptographyUtil())
                .clearUser().blockingAwait();

        assertEquals(Outcome.SIGNED_OUT, this.tap());
        this.assertSent(0);
    }

    @Test
    public void aTagWithoutAFreshAlignmentIsNotAskedAbout() {
        final long tenDaysAgo = System.currentTimeMillis() - 10L * 24 * 3_600_000L;
        OpenTagViewerDatabase.getInstance(this.context).ownedBeaconDao().updateAccessoryJson(
                this.tags.ids().get(0), SeededTags.accessory(0, tenDaysAgo));

        assertEquals(Outcome.UPDATED, this.tap());
        this.assertSent(1);
    }

    @Test
    public void drawingAWidgetIsNoRequest() {
        final MapWidgetDrawing drawing =
                new MapWidgetDrawing(this.context, WIDGET, this.store.settings(WIDGET));
        final List<SizeF> sizes = WidgetSizes.of(new Bundle());
        drawing.bringInTheMap(sizes, Tiles.Use.FRESH, () -> false);

        assertEquals(new HashSet<>(this.tags.ids()),
                new HashSet<>(drawing.draw(sizes, 0L, 1).getTagIds()));
        this.assertSent(0);
    }

    @Test
    public void aWidgetThatIsGoneIsNoRequest() {
        this.store.forget(WIDGET);

        assertEquals(Outcome.NEEDS_THE_APP, this.tap());
        this.assertSent(0);
    }

    @Test
    public void emptyAnswersAreNoUpdate() {
        final String id = this.tags.ids().get(0);
        this.store.forgetTags();
        this.store.saveSettings(WIDGET, MapWidgetSettings.builder().onlyTags(Set.of(id)).build());
        this.apple.answering(200, "");

        assertEquals(Outcome.PAUSED, this.tap());
        assertNull(this.store.answeredAt(id));
    }
}
