package dev.wander.android.opentagviewer.widget;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.InvalidationTracker;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.db.datastore.UserAuthDataStore;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.python.PythonAppleService;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Notices, while the app is running, that what the widgets show has changed.
 *
 * <p><b>It watches the data and not the screens.</b> Tags are removed, renamed, hidden, imported and
 * erased in half a dozen places, and one that forgot to say so would leave a deleted tag's position
 * on the home screen. The database says so itself, whoever wrote to it.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MapWidgetTriggers {
    private static final String TAG = MapWidgetTriggers.class.getSimpleName();

    private static final String TAGS = "OwnedBeacons";
    private static final String POSITIONS = "LocationReport";
    private static final String NAMES = "BeaconNamingRecord";
    private static final String OPTIONS = "UserBeaconOptions";

    /** Several writes belong together, so the last one is waited for. */
    private static final long SETTLE_MS = 1_000L;
    /** New positions can come in every few seconds while the background scan hears a tag. */
    private static final long BETWEEN_REDRAWS_MS = TimeUnit.MINUTES.toMillis(1);

    /** How many map screens are visible. Two for a moment while one replaces the other. */
    private static volatile int mapsOpen;
    private static boolean watching;
    /** Held so that it is not collected. */
    @Nullable
    private static Disposable settingsWatch;
    @Nullable
    private static Disposable signInWatch;

    /** From the application's {@code onCreate}, in the main process. */
    public static void start(@NonNull final Application app) {
        app.registerActivityLifecycleCallbacks(new MapScreens(app));
        PythonAppleService.setOnAppleAnswered((beaconIds, upToNow) -> {
            PhoneGate.of(app).theAppFetchedSuccessfully();
            if (upToNow) {
                new MapWidgetStore(app).answeredAbout(beaconIds, System.currentTimeMillis());
            }
        });
        Schedulers.io().scheduleDirect(() -> {
            // Nobody without a widget pays for one: not even the database is opened.
            if (MapWidgets.ids(app).length > 0) {
                watchWhatIsShown(app);
                // Android forgets an app's jobs when it is force-stopped.
                MapWidgetJobs.matchToSettings(app);
            }
        });
    }

    /** Whether the map is on screen, and so doing its own fetching. */
    static boolean isMapOpen() {
        return mapsOpen > 0;
    }

    /** Called again and again, and does it once. */
    static synchronized void watchWhatIsShown(@NonNull final Context context) {
        if (watching) {
            return;
        }
        watching = true;
        final Context app = context.getApplicationContext();
        final InvalidationTracker.Observer observer = new InvalidationTracker.Observer(
                TAGS, POSITIONS, NAMES, OPTIONS) {
            @Override
            public void onInvalidated(@NonNull final Set<String> tables) {
                dataChanged(app, tables);
            }
        };
        Schedulers.io().scheduleDirect(() -> OpenTagViewerDatabase.getInstance(app)
                .getInvalidationTracker().addObserver(observer));

        // The store and not the screens: there are four ways to be signed out in this app.
        signInWatch = UserAuthDataStore.getInstance(app).data()
                .map(stored -> stored.contains(UserAuthDataStore.APPLE_ACCOUNT))
                .distinctUntilChanged()
                .skip(1)
                .subscribeOn(Schedulers.io())
                .subscribe(signedIn -> {
                    if (signedIn) {
                        MapWidgets.redrawAll(app);
                    } else {
                        MapWidgets.somebodySignedOut(app);
                        // A refresh may have restored the account while everything was being
                        // erased, after the screen had already dropped it.
                        PythonAppleService.forget();
                    }
                }, error -> Log.w(TAG, "No longer watching the sign-in", error));

        // Which tags are hidden, and the language of the status line.
        settingsWatch = UserSettingsDataStore.getInstance(app).data()
                .map(stored -> stored.get(UserSettingsDataStore.SHOW_APPLE_DEVICES)
                        + "," + stored.get(UserSettingsDataStore.LANGUAGE))
                .distinctUntilChanged()
                .skip(1)
                .subscribeOn(Schedulers.io())
                .subscribe(changed -> MapWidgets.redrawAll(app),
                        error -> Log.w(TAG, "No longer watching the settings", error));
    }

    private static void dataChanged(final Context app, final Set<String> tables) {
        if (tables.contains(TAGS) && aTagThatIsShownIsGone(app)) {
            Log.i(TAG, "A tag on a widget was removed; taking it off the home screen");
            MapWidgets.tagsWereRemoved(app);
            return;
        }
        // While the map is open there is a redraw to come anyway, when it is left. See MapScreens.
        if (!isMapOpen()) {
            final boolean renamed = tables.contains(NAMES) || tables.contains(OPTIONS);
            MapWidgets.redrawAll(app, renamed ? SETTLE_MS : BETWEEN_REDRAWS_MS);
        }
    }

    private static boolean aTagThatIsShownIsGone(final Context app) {
        final MapWidgetStore store = new MapWidgetStore(app);
        final Set<String> shown = new HashSet<>();
        for (final int id : MapWidgets.ids(app)) {
            shown.addAll(store.tagsDrawn(id));
        }
        if (shown.isEmpty()) {
            return false;
        }
        final List<String> held = OpenTagViewerDatabase.getInstance(app).ownedBeaconDao().getAll()
                .stream().map(tag -> tag.id).collect(Collectors.toList());
        return !held.containsAll(shown);
    }

    private static final class MapScreens implements Application.ActivityLifecycleCallbacks {
        private final Context app;

        private MapScreens(final Context app) {
            this.app = app;
        }

        @Override
        public void onActivityStarted(@NonNull final Activity activity) {
            if (activity instanceof MapsActivity) {
                mapsOpen++;
            }
        }

        @Override
        public void onActivityStopped(@NonNull final Activity activity) {
            if (!(activity instanceof MapsActivity)) {
                return;
            }
            mapsOpen--;
            if (!activity.isChangingConfigurations()) {
                MapWidgets.redrawAll(this.app, SETTLE_MS);
                // The usual way new positions come in, and somebody is about to look at them. The
                // map alone: this asks Apple nothing.
                MapWidgets.inBackground(() -> MapWidgetJobs.loadMapsOf(
                        this.app, MapWidgets.ids(this.app)));
            }
        }

        @Override
        public void onActivityCreated(@NonNull final Activity activity, final Bundle state) {
        }

        @Override
        public void onActivityResumed(@NonNull final Activity activity) {
        }

        @Override
        public void onActivityPaused(@NonNull final Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(
                @NonNull final Activity activity, @NonNull final Bundle state) {
        }

        @Override
        public void onActivityDestroyed(@NonNull final Activity activity) {
        }
    }
}
