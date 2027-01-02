package dev.wander.android.opentagviewer.ui.login;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import dev.wander.android.opentagviewer.DeviceStateGuard;
import dev.wander.android.opentagviewer.Eventually;
import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.anisette.FakeAnisetteSource;
import dev.wander.android.opentagviewer.db.datastore.UserAuthDataStore;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.repo.UserAuthRepository;
import dev.wander.android.opentagviewer.db.repo.UserSettingsRepository;
import dev.wander.android.opentagviewer.db.repo.model.UserSettings;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.python.FakeAppleAuthService;
import dev.wander.android.opentagviewer.service.web.FakeAnisetteServerTester;
import dev.wander.android.opentagviewer.ui.maps.FakeMapProvider;
import dev.wander.android.opentagviewer.ui.maps.MapProviderFactory;
import dev.wander.android.opentagviewer.util.android.AppCryptographyUtil;

/** The sign-in window over the map: its menus, the map changing behind it, and it closing. */
@LargeTest
@RunWith(AndroidJUnit4.class)
public class TheSignInWindowTest {

    /** Every map the screen started, in order. */
    private final List<FakeMapProvider> maps = new CopyOnWriteArrayList<>();

    private ActivityScenario<MapsActivity> scenario;

    private FakeAppleAuthService apple;

    private PyObject appleDouble;

    private DeviceStateGuard deviceState;

    @Before
    public void nobodyIsSignedIn() {
        this.deviceState = DeviceStateGuard.capture(getInstrumentation().getTargetContext());
        signEverybodyOut();

        // OpenStreetMap first, and AMap with a key already there: those two are what they are in
        // every build, where Google becomes OpenStreetMap in one that has no key for it.
        settings().storeUserSettings(UserSettings.builder()
                .mapProvider(MapProviderFactory.PROVIDER_OSM)
                .amapApiKey("not-a-real-key")
                // Neither offer is what this is about, and each would cover the map.
                .icloudOfferMade(true)
                .anisetteUpgradeOffered(true)
                .build()).blockingAwait();

        this.apple = FakeAppleAuthService.signsInImmediately();
        AppDependencies.replaceAuthService(this.apple);
        AppDependencies.replaceServerTester(FakeAnisetteServerTester.thatIsUp());
        AppDependencies.replaceAnisette(settings ->
                FakeAnisetteSource.unavailable("Unable to resolve host apps.mzstatic.com"));
        MapProviderFactory.replaceWith(() -> {
            final FakeMapProvider map = new FakeMapProvider();
            this.maps.add(map);
            return map;
        });

        // The map restores the account through Python once somebody has signed in.
        if (!Python.isStarted()) {
            Python.start(new AndroidPlatform(getInstrumentation().getTargetContext()));
        }
        this.appleDouble = Python.getInstance().getModule("apple_test_double");
        this.appleDouble.callAttr("install");
        this.appleDouble.callAttr("clearReports");
    }

    private void openTheMapSignedOut() {
        this.scenario = ActivityScenario.launch(
                MapsActivity.toSignIn(getInstrumentation().getTargetContext()));
    }

    private void openTheWelcomeStep() {
        this.openTheMapSignedOut();
        Eventually.check(() -> onView(withId(R.id.mapProviderRow))
                .perform(scrollTo()).check(matches(isDisplayed())));
    }

    @After
    public void putTheRealOnesBack() {
        if (this.scenario != null) {
            this.scenario.close();
        }
        if (this.appleDouble != null) {
            this.appleDouble.callAttr("uninstall");
        }
        MapProviderFactory.reset();
        AppDependencies.reset();
        getInstrumentation().waitForIdleSync();
        signEverybodyOut();
        this.deviceState.restore();
    }

    @Test
    public void choosingAnotherMapChangesTheOneBehindTheWindow() {
        this.openTheWelcomeStep();
        assertEquals("one map behind the window to begin with", 1, this.maps.size());

        openTheMapMenu();
        onView(withText(R.string.map_provider_amap)).inRoot(isPlatformPopup()).perform(click());

        Eventually.check(() -> assertEquals("the new choice starts at once", 2, this.maps.size()));
        Eventually.check(() -> this.scenario.onActivity(screen -> {
            final ViewGroup map = screen.findViewById(R.id.map);
            assertEquals("and the old one is gone", 1, map.getChildCount());
        }));
        // Still the one window over it, not a second one opened by the map that was rebuilt.
        Eventually.check(() -> onView(withId(R.id.mapProviderSelectDropdown))
                .check(matches(withText(R.string.map_provider_amap))));
        Eventually.check(() -> assertEquals(MapProviderFactory.PROVIDER_AMAP,
                settings().getUserSettings().getMapProvider()));
    }

    /** Touching the name of the row opens it, with the current choice where the row was. */
    @Test
    public void theMenuOpensWithTheCurrentChoiceOnItsRow() {
        this.openTheWelcomeStep();
        final int[] row = new int[1];
        onView(withId(R.id.mapProviderRow)).perform(scrollTo());
        openTheMapMenu();
        onView(withId(R.id.mapProviderRow)).check((view, missing) -> row[0] = middleOnScreen(view));

        onView(withText(R.string.map_provider_osm)).inRoot(isPlatformPopup())
                .check((choice, missing) ->
                        assertEquals("the choice lies on the row", row[0], middleOnScreen(choice), 3));
    }

    /** On the value itself, and Back closes the menu again, which it only does with the focus. */
    @Test
    public void oneTapOnTheValueOpensTheMenuAndBackClosesIt() {
        this.openTheWelcomeStep();
        onView(withId(R.id.mapProviderSelectDropdown)).perform(scrollTo(), click());

        Eventually.check(() -> onView(withText(R.string.map_provider_osm))
                .inRoot(isPlatformPopup()).check(matches(isDisplayed())));

        getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        Eventually.check(() -> onView(withId(R.id.mapProviderSelectDropdown)).check((view, missing) ->
                assertFalse("still open", ((FieldDropDown) view).isPopupShowing())));

        // The focus is still on the field, which is where a keyboard finds it.
        getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        Eventually.check(() -> onView(withId(R.id.mapProviderSelectDropdown)).check((view, missing) ->
                assertTrue("Enter did not open it", ((FieldDropDown) view).isPopupShowing())));
    }

    /** With every choice in view, Android's list let go of the arrow keys and the menu closed. */
    @Test
    public void theMenuCanBeUsedWithAKeyboard() {
        this.openTheWelcomeStep();
        openTheMapMenu();
        final int[] current = new int[1];
        final int[] next = new int[1];
        final String[] wanted = new String[1];
        onView(withId(R.id.mapProviderSelectDropdown)).check((view, missing) -> {
            final FieldDropDown field = (FieldDropDown) view;
            final int count = field.getAdapter().getCount();
            for (int i = 0; i < count; i++) {
                if (field.getText().toString().equals(field.getAdapter().getItem(i))) {
                    current[0] = i;
                }
            }
            next[0] = current[0] + 1 < count ? current[0] + 1 : current[0] - 1;
            wanted[0] = String.valueOf(field.getAdapter().getItem(next[0]));
        });
        final int arrow = next[0] > current[0] ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP;

        getInstrumentation().sendKeyDownUpSync(arrow);
        checkTheMenuIsOpenAt(current[0]);
        getInstrumentation().sendKeyDownUpSync(arrow);
        checkTheMenuIsOpenAt(next[0]);

        getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        Eventually.check(() -> onView(withId(R.id.mapProviderSelectDropdown))
                .check(matches(withText(wanted[0])))
                .check((view, missing) ->
                        assertFalse("still open", ((FieldDropDown) view).isPopupShowing())));
    }

    private static void checkTheMenuIsOpenAt(final int position) {
        Eventually.check(() -> onView(withId(R.id.mapProviderSelectDropdown)).check((view, missing) -> {
            final FieldDropDown field = (FieldDropDown) view;
            assertTrue("the menu closed", field.isPopupShowing());
            assertEquals("on another choice", position, field.getListSelection());
            final AbsListView list = (AbsListView) ((MenuRowAdapter) field.getAdapter()).getList();
            assertTrue("no highlight", IntStream.of(list.getSelector().getState())
                    .anyMatch(state -> state == android.R.attr.state_focused));
        }));
    }

    /** French has the longest name for a row, and it lost its end at Android's largest text size. */
    @Test
    public void aLongRowNameIsWholeInTheLargestText() {
        final Context app = getInstrumentation().getTargetContext();
        final Configuration large = new Configuration(app.getResources().getConfiguration());
        large.fontScale = 2f;
        large.setLocale(Locale.FRENCH);
        final Context context = new ContextThemeWrapper(
                app.createConfigurationContext(large), R.style.Theme_OpenTagViewer_SignInWindow);

        getInstrumentation().runOnMainSync(() -> {
            final View rows = LayoutInflater.from(context).inflate(R.layout.main_app_settings, null);
            ((TextView) rows.findViewById(R.id.mapProviderSelectDropdown))
                    .setText(context.getString(R.string.map_provider_google));
            // As wide as they are in the window on a phone 360 dp wide.
            final int width = Math.round(308 * context.getResources().getDisplayMetrics().density);
            rows.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            rows.layout(0, 0, rows.getMeasuredWidth(), rows.getMeasuredHeight());

            final TextView name = rows.findViewById(R.id.selectMapProviderTitle);
            assertEquals(context.getString(R.string.map_provider), name.getText().toString());
            assertTrue("lines that are not shown", name.getLineCount() <= name.getMaxLines());
            assertTrue("cut off at the bottom", name.getLayout().getHeight()
                    <= name.getHeight() - name.getPaddingTop() - name.getPaddingBottom());
        });
    }

    /** Seen once: scrolled to a cursor nobody can see, a row read "Er" instead of "English". */
    @Test
    public void aRowShowsItsWholeValue() {
        this.openTheWelcomeStep();
        onView(withId(R.id.mapProviderSelectDropdown)).check((view, missing) -> {
            final TextView value = (TextView) view;
            final int room = value.getWidth()
                    - value.getCompoundPaddingLeft() - value.getCompoundPaddingRight();
            assertEquals("the text does not end where its room ends", room,
                    value.getLayout().getLineRight(0) - value.getScrollX(), 2);
            assertEquals("cut short", 0, value.getLayout().getEllipsisCount(0));
        });
    }

    /** In the middle of the room there is, which is what the scroller's content fills. */
    @Test
    public void theWindowSitsInTheMiddle() {
        this.openTheWelcomeStep();
        final int[] room = new int[1];
        onView(withId(R.id.app_login_container))
                .check((view, missing) -> room[0] = middleOnScreen(view));
        onView(withId(R.id.login_window)).check((window, missing) ->
                assertEquals("the window is off centre", room[0], middleOnScreen(window), 3));
    }

    /** The opening animation clips the menu. It must never get hold of the screen instead. */
    @Test
    public void openingAMenuLeavesTheScreenItselfAlone() {
        this.openTheWelcomeStep();
        openTheMapMenu();

        onView(withId(R.id.login_window)).check((window, missing) -> {
            final ViewGroup decor = (ViewGroup) window.getRootView();
            // Not the decor itself: Android's own theme clips that one (windowClipToOutline).
            assertFalse(decor.getChildAt(0).getClipToOutline());
        });
    }

    /**
     * <b>One map from start to finish.</b> Signing in closes the window, and the controls appear
     * on the map that was there all along.
     */
    @Test
    public void signingInLeavesTheSameMapWithItsControls() {
        AppDependencies.replaceAnisette(settings -> FakeAnisetteSource.ready());
        this.openTheMapSignedOut();
        Eventually.check(() -> onView(withId(R.id.email_or_phone_input_field))
                .perform(scrollTo()).check(matches(isDisplayed())));

        final MapsActivity[] before = new MapsActivity[1];
        this.scenario.onActivity(screen -> {
            before[0] = screen;
            assertEquals("no controls while nobody is signed in", View.INVISIBLE,
                    screen.findViewById(R.id.more_dropdown_top_right).getVisibility());
        });

        onView(withId(R.id.email_or_phone_input_field))
                .perform(scrollTo(), replaceText("someone@example.com"));
        onView(withId(R.id.password_input_field))
                .perform(scrollTo(), replaceText("hunter2"), closeSoftKeyboard());
        Eventually.perform("the sign in button", () -> this.apple.timesCalled("login") > 0,
                () -> onView(withId(R.id.login_button_main)).perform(scrollTo(), click()));

        Eventually.check(() -> onView(withId(R.id.button_more_settings))
                .check(matches(isDisplayed())));
        assertEquals("a second map was loaded", 1, this.maps.size());
        this.scenario.onActivity(screen -> assertSame("the map screen was replaced", before[0], screen));
    }

    private static void openTheMapMenu() {
        onView(withId(R.id.selectMapProviderTitle)).perform(scrollTo(), click());
        Eventually.check(() -> onView(withText(R.string.map_provider_osm))
                .inRoot(isPlatformPopup()).check(matches(isDisplayed())));
    }

    private static int middleOnScreen(final View view) {
        final int[] position = new int[2];
        view.getLocationOnScreen(position);
        return position[1] + view.getHeight() / 2;
    }

    private static UserSettingsRepository settings() {
        return new UserSettingsRepository(
                UserSettingsDataStore.getInstance(getInstrumentation().getTargetContext()));
    }

    private static void signEverybodyOut() {
        final UserAuthRepository auth = new UserAuthRepository(
                UserAuthDataStore.getInstance(getInstrumentation().getTargetContext()),
                new AppCryptographyUtil());
        Eventually.check(() -> {
            auth.clearUser().blockingAwait();
            SystemClock.sleep(50);
            assertEquals(true, auth.getUserAuth().blockingFirst().isEmpty());
        });
    }
}
