package dev.wander.android.opentagviewer.widget;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import dev.wander.android.opentagviewer.anisette.AnisetteSource;
import dev.wander.android.opentagviewer.data.model.BeaconInformation;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.repo.UserSettingsRepository;
import dev.wander.android.opentagviewer.db.repo.model.AppleUserData;
import dev.wander.android.opentagviewer.db.repo.model.UserSettings;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.python.AccessoryRequest;
import dev.wander.android.opentagviewer.python.AccountRestore;
import dev.wander.android.opentagviewer.python.LimitedFetch;
import dev.wander.android.opentagviewer.python.PythonAppleAccount;
import dev.wander.android.opentagviewer.python.PythonAppleService;
import dev.wander.android.opentagviewer.python.PythonLock;
import dev.wander.android.opentagviewer.util.rx.RefreshPolicy;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Trigger;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.Period;
import dev.wander.android.opentagviewer.widget.RefreshRun.Result;
import dev.wander.android.opentagviewer.widget.RefreshRun.Session;

/**
 * {@link RefreshRun} on this phone: its database, its account and its network.
 *
 * <p><b>The only code of the widget that leads to Apple.</b> The rules are not in here but in
 * {@link RefreshRun}, {@link AppleRequestGate} and {@code report_limits.py}, which are tested
 * without a phone. Blocks for as long as the run takes.
 */
final class MapWidgetRefresh {
    private static final String TAG = MapWidgetRefresh.class.getSimpleName();

    private static final int A_DAY = 24;
    private static final int A_WEEK = 7 * A_DAY;
    /** One ordinary request reaches this far back. */
    private static final long ONE_REQUEST_REACHES_MS = TimeUnit.HOURS.toMillis(72);
    /**
     * A tag counts as due a little early, because Android runs the job at some moment within the
     * last fifth of the interval and not at its end.
     */
    private static final double DUE_AFTER = 0.8;

    private final Context context;
    private final BooleanSupplier stopped;
    private final BeaconRepository beacons;
    private final MapWidgetStore store;
    private final RefreshPolicy sharedWithTheMap = RefreshPolicy.forLocations();

    MapWidgetRefresh(@NonNull final Context context, @NonNull final BooleanSupplier stopped) {
        this.context = context.getApplicationContext();
        this.stopped = stopped;
        this.beacons = new BeaconRepository(OpenTagViewerDatabase.getInstance(this.context));
        this.store = new MapWidgetStore(this.context);
    }

    /** @param widgetId the widget that was tapped; not looked at for an automatic run */
    Result run(final Trigger trigger, final int widgetId) {
        final Result result = new RefreshRun(PhoneGate.of(this.context), trigger, new ThisPhone(),
                trigger == Trigger.MANUAL ? new TagsOfOne(widgetId) : new TagsThatAreDue(),
                new StoredSession()).run();
        Log.i(TAG, "Widget refresh (" + trigger + "): " + result.getOutcome());
        return result;
    }

    private final class ThisPhone implements RefreshRun.Phone {
        @Nullable
        @Override
        public String login() {
            return StoredLogin.idOf(MapWidgetRefresh.this.context);
        }

        @Override
        public boolean isOnline() {
            final ConnectivityManager networks =
                    MapWidgetRefresh.this.context.getSystemService(ConnectivityManager.class);
            final NetworkCapabilities current =
                    networks.getNetworkCapabilities(networks.getActiveNetwork());
            return current != null
                    && current.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        }

        @Override
        public boolean isMapOpen() {
            return MapWidgetTriggers.isMapOpen();
        }

        @Override
        public boolean wasFetchedMomentsAgo() {
            // The last argument is about the lock, which this run holds itself when it matters.
            return !MapWidgetRefresh.this.sharedWithTheMap
                    .decide(this.now(), true, true, false).shouldRefresh();
        }

        @Override
        public void markFetched(final long startedAt) {
            MapWidgetRefresh.this.sharedWithTheMap.markFetched(startedAt);
        }

        @Override
        public boolean isStopped() {
            return MapWidgetRefresh.this.stopped.getAsBoolean();
        }

        @Override
        public long now() {
            return System.currentTimeMillis();
        }

        @Nullable
        @Override
        public <T> T ifNobodyIsFetching(final Callable<T> work) throws Exception {
            return PythonLock.holdingIfFree(work);
        }
    }

    /** What both kinds of run have in common: which tags are cheap to ask about, and storing. */
    private abstract class Tags implements RefreshRun.Tags {

        /** The tags wanted, and for which of them the whole week is. */
        abstract Map<BeaconInformation, Boolean> wanted();

        @Override
        public List<TagToAsk> toAsk() {
            final Map<String, String> plists = new LinkedHashMap<>();
            final Map<String, TagToAsk> all = new LinkedHashMap<>();
            for (final Map.Entry<BeaconInformation, Boolean> each : this.wanted().entrySet()) {
                final BeaconInformation tag = each.getKey();
                plists.put(tag.getBeaconId(), tag.getOwnedBeaconPlistRaw());
                all.put(tag.getBeaconId(),
                        new TagToAsk(null, lastChecked(tag), each.getValue()));
            }

            final List<TagToAsk> cheap = new ArrayList<>();
            // Leaves out the retired ones and those the app itself is waiting with.
            for (final AccessoryRequest request : Patient.first(MapWidgetRefresh.this.beacons
                    .toScheduledAccessoryRequests(plists), Patient.STARTING_MS)) {
                // No alignment, or an old one: that is a search through days of keys, which only
                // the app does, where somebody can see it running.
                if (!Patient.first(MapWidgetRefresh.this.beacons
                        .aFetchOfTheseWouldBeSlow(List.of(request)))) {
                    final TagToAsk tag = all.get(request.getBeaconId());
                    cheap.add(new TagToAsk(request, tag.getLastChecked(), tag.isWholeWeek()));
                }
            }
            Log.d(TAG, "Of " + all.size() + " tags, " + cheap.size() + " can be asked about");
            cheap.sort(TagToAsk.OLDEST_CHECKED_FIRST);
            return cheap;
        }

        @Override
        public void store(final TagToAsk tag, final LimitedFetch answer) {
            final String beaconId = tag.getRequest().getBeaconId();
            MapWidgetRefresh.this.store.asked(beaconId, System.currentTimeMillis());
            if (answer.getResult() != null) {
                this.storeReports(answer);
            }
            if (answer.isAnswered()) {
                // Last, so that a time is never claimed for reports that could not be stored.
                MapWidgetRefresh.this.store.answeredAbout(
                        Set.of(beaconId), System.currentTimeMillis());
            }
        }

        private void storeReports(final LimitedFetch answer) {
            if (answer.getReason() == null) {
                Patient.done(MapWidgetRefresh.this.beacons.storeFetchResult(answer.getResult())
                        .ignoreElements());
            } else {
                // Part of a week. The positions are good, but it was not a finished search, and
                // recording it as one would keep the rest of that week from being asked for.
                Patient.done(MapWidgetRefresh.this.beacons
                        .storeToLocationCache(answer.getResult().getReports()).ignoreElements());
            }
        }
    }

    private final class TagsOfOne extends Tags {
        private final int widgetId;

        private TagsOfOne(final int widgetId) {
            this.widgetId = widgetId;
        }

        @Override
        Map<BeaconInformation, Boolean> wanted() {
            if (!MapWidgetRefresh.this.store.hasSettings(this.widgetId) && IntStream.of(
                    MapWidgets.ids(MapWidgetRefresh.this.context)).noneMatch(id -> id == this.widgetId)) {
                // Taken off the home screen since the tap. What is left are a new widget's
                // settings, and those are every tag there is.
                return Map.of();
            }
            final MapWidgetSettings settings =
                    MapWidgetRefresh.this.store.settings(this.widgetId);
            final long longAgo = System.currentTimeMillis() - ONE_REQUEST_REACHES_MS;
            final Map<BeaconInformation, Boolean> wanted = new LinkedHashMap<>();
            for (final BeaconInformation tag
                    : new WidgetTags(MapWidgetRefresh.this.context).shownBy(settings)) {
                final Long scanned = tag.getFruitlessScans() > 0 ? null : tag.getLastScanAt();
                wanted.put(tag, settings.getPeriod() == Period.WEEK
                        && (scanned == null || scanned < longAgo));
            }
            return wanted;
        }
    }

    private final class TagsThatAreDue extends Tags {
        @Override
        Map<BeaconInformation, Boolean> wanted() {
            final long now = System.currentTimeMillis();
            final List<BeaconInformation> all =
                    new WidgetTags(MapWidgetRefresh.this.context).all();
            final Set<String> due = new HashSet<>();
            for (final int id : MapWidgets.ids(MapWidgetRefresh.this.context)) {
                final MapWidgetSettings settings = MapWidgetRefresh.this.store.settings(id);
                if (!settings.refreshesItself()) {
                    continue;
                }
                final double wait =
                        DUE_AFTER * TimeUnit.HOURS.toMillis(settings.getRefreshHours());
                for (final BeaconInformation tag : all) {
                    final Long last = lastChecked(tag);
                    if (settings.shows(tag.getBeaconId()) && (last == null || now - last >= wait)) {
                        due.add(tag.getBeaconId());
                    }
                }
            }
            final Map<BeaconInformation, Boolean> wanted = new LinkedHashMap<>();
            for (final BeaconInformation tag : all) {
                if (due.contains(tag.getBeaconId())) {
                    wanted.put(tag, false);
                }
            }
            return wanted;
        }
    }

    /** By the app or by a widget. A time still to come is from before the clock was put back. */
    @Nullable
    private Long lastChecked(final BeaconInformation tag) {
        final long now = System.currentTimeMillis();
        Long latest = null;
        for (final Long each : new Long[]{
                tag.getLastScanAt(), this.store.askedAt(tag.getBeaconId())}) {
            if (each != null && each <= now && (latest == null || each > latest)) {
                latest = each;
            }
        }
        return latest;
    }

    private final class StoredSession implements RefreshRun.Apple {
        private boolean fromThisPhone;

        @Override
        public Session open(final String login) throws Exception {
            final Context app = MapWidgetRefresh.this.context;
            final UserSettings settings = Patient.call(new UserSettingsRepository(
                    UserSettingsDataStore.getInstance(app))::getUserSettings, Patient.READING_MS);
            // From here to the restored account it is this one object, so nothing on the way can
            // register a new machine with Apple for one that is lost.
            final AnisetteSource anisette =
                    AccountRestore.anisetteFor(app, settings).withoutProvisioning();
            this.fromThisPhone = anisette.wasSessionEstablishedLocally();

            // Either way round it would be a machine Apple has not seen with this session.
            if (Patient.call(anisette::ensureReady, Patient.STARTING_MS) != this.fromThisPhone) {
                Log.w(TAG, "This session belongs to another machine: "
                        + anisette.unavailableReason());
                return Session.WRONG_MACHINE;
            }

            if (PythonAppleService.getInstance() != null) {
                return Session.READY;
            }
            final Optional<AppleUserData> stored = StoredLogin.read(app);
            if (stored.isEmpty()) {
                return Session.SIGNED_OUT;
            }
            final PythonAppleAccount account = Patient.first(
                    AccountRestore.restore(stored.get(), anisette), Patient.STARTING_MS,
                    PythonAppleService::forget);
            // Restoring takes seconds. Somebody who signed out meanwhile must stay signed out, also
            // if they do it right between the two. Signing out drops the account first and the
            // stored login after, with an erase in between, so an account taken on in that time is
            // dropped by MapWidgetTriggers when the login goes.
            if (!login.equals(StoredLogin.idOf(app))) {
                PythonAppleService.forget(account);
                return Session.SIGNED_OUT;
            }
            PythonAppleService.setupUnlessSignedIn(account);
            if (!login.equals(StoredLogin.idOf(app))) {
                PythonAppleService.forget(account);
                return Session.SIGNED_OUT;
            }
            return Session.READY;
        }

        @Nullable
        @Override
        public LimitedFetch ask(final TagToAsk tag, final int maxRequests) {
            final PythonAppleService service = PythonAppleService.getInstance();
            if (service == null) {
                return null;
            }
            // A week needs three requests. With fewer left, the newest days matter most.
            final boolean wholeWeek =
                    tag.isWholeWeek() && maxRequests >= AppleRequestGate.MAX_PER_TAG;
            return service.getReportsWithinLimits(tag.getRequest(), wholeWeek ? A_WEEK : A_DAY,
                    wholeWeek, maxRequests, this.fromThisPhone);
        }
    }
}
