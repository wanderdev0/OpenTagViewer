package dev.wander.android.opentagviewer.python;

import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.chaquo.python.Kwarg;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.util.HashSet;
import java.util.Set;

public class PythonAppleService {
    private static final String TAG = PythonAppleService.class.getSimpleName();

    private static final String MODULE_MAIN = "main";

    private final PythonAppleAccount account;

    public static PythonAppleService INSTANCE = null;

    /**
     * Take this account as the signed-in one, closing whatever was here before.
     *
     * <p><b>Replacing used to leak the old one.</b> An {@code AppleAccount} owns an aiohttp
     * session, a connector and an event loop, and dropping the reference releases none of it -
     * Python's collector tries and fails, leaving two sockets open per discarded account. This
     * screen is rebuilt on any theme, language or map-provider change, so somebody toggling dark
     * mode a few times accumulates them. See issue #133.
     */
    public static PythonAppleService setup(PythonAppleAccount account) {
        final PythonAppleService previous;
        final PythonAppleService now = new PythonAppleService(account);

        // Only the swap is guarded. Closing waits for PythonLock, which a fetch can hold for long.
        synchronized (SWAPPING) {
            previous = INSTANCE;
            INSTANCE = now;
        }

        if (previous != null && previous.account != account) {
            closing.accept(previous.account);
        }

        return now;
    }

    private static final Object SWAPPING = new Object();

    /** Replaced in tests of who is signed in, which have no Python to close an account with. */
    @VisibleForTesting
    static Consumer<PythonAppleAccount> closing = PythonAppleService::closeQuietly;

    /**
     * Take this account only if there is none yet, for the widget.
     *
     * <p>The map may restore its own while the widget is restoring one. The map's then stays, and
     * this one is closed.
     */
    public static PythonAppleService setupUnlessSignedIn(final PythonAppleAccount account) {
        final PythonAppleService existing;
        synchronized (SWAPPING) {
            existing = INSTANCE;
            if (existing == null) {
                INSTANCE = new PythonAppleService(account);
                return INSTANCE;
            }
        }
        closing.accept(account);
        return existing;
    }

    /**
     * Let go of this account and close it, for somebody who signed out while it was being restored.
     * An account that took its place in the meantime stays.
     */
    public static void forget(final PythonAppleAccount account) {
        synchronized (SWAPPING) {
            if (INSTANCE != null && INSTANCE.account == account) {
                INSTANCE = null;
            }
        }
        closing.accept(account);
    }

    /** Hears which tags Apple answered about in the app's own fetches. Not in the widget's. */
    public interface AppleAnswered {
        /** @param upToNow false for a day in the past, which says nothing about where a tag is */
        void about(Set<String> beaconIds, boolean upToNow);
    }

    private static volatile AppleAnswered onAppleAnswered = (beaconIds, upToNow) -> { };

    public static void setOnAppleAnswered(final AppleAnswered listener) {
        onAppleAnswered = listener;
    }

    /** Never fails: the fetch it reports on is a good one, whatever the listener makes of it. */
    static void tellAppleAnswered(final Set<String> beaconIds, final boolean upToNow) {
        try {
            if (!beaconIds.isEmpty()) {
                onAppleAnswered.about(beaconIds, upToNow);
            }
        } catch (final RuntimeException e) {
            Log.w(TAG, "Whoever wanted to know that Apple answered failed over it", e);
        }
    }

    /** Those Apple said something about, reports or none. Empty bodies are not among them. */
    private static Set<String> answeredAbout(final PyObject returned) {
        final Set<String> answered = new HashSet<>();
        for (final var each : returned.asMap().entrySet()) {
            final PyObject said = each.getValue().asMap().get("appleAnswered");
            if (said != null && said.toBoolean()) {
                answered.add(each.getKey().toString());
            }
        }
        return answered;
    }

    /**
     * Let go of the signed-in account, closing it.
     *
     * <p>For signing out, which is the clearest case of an account nobody will use again. Safe
     * to call when there is none.
     */
    public static void forget() {
        final PythonAppleService previous;
        synchronized (SWAPPING) {
            previous = INSTANCE;
            INSTANCE = null;
        }

        if (previous != null) {
            closing.accept(previous.account);
        }
    }

    /**
     * Close an account's session, and never fail for it.
     *
     * <p>Every caller is discarding the account regardless, so there is nothing useful to do
     * about a failure except say so - and this runs on paths that are already recovering from
     * something else, where a new exception would replace the original problem with this one.
     */
    private static void closeQuietly(final PythonAppleAccount account) {
        if (account == null) {
            return;
        }

        try {
            PythonLock.holding(() -> {
                final var module = Python.getInstance().getModule(MODULE_MAIN);
                module.callAttr("closeAccount", new Kwarg("account", account.getAccountObj()));
                return null;
            });
        } catch (final Exception e) {
            Log.w(TAG, "Could not close a discarded Apple account", e);
        }
    }

    public static PythonAppleService getInstance() {
        return INSTANCE;
    }

    /**
     * Whether a fetch or an account change is currently in progress.
     *
     * <p>Delegates to {@link PythonLock}. Kept here because the periodic refresh asks this
     * service, and where the lock lives is not its business.
     */
    public static boolean isBusy() {
        return PythonLock.isBusy();
    }

    private PythonAppleService(PythonAppleAccount account) {
        this.account = account;
    }

    /**
     * The signed-in account, for the iCloud flow.
     *
     * <p><b>This one, not a second one restored from the same stored JSON.</b> One install is
     * one device to Apple (rule 11), and a parallel account would be a second HTTP session on a
     * second event loop presenting the same identity.
     */
    public PythonAppleAccount getAccount() {
        return this.account;
    }

    /**
     * The account to fetch with, read once the caller holds {@link PythonLock}.
     *
     * <p><b>Not necessarily this service's own.</b> A theme or language change rebuilds
     * {@code MapsActivity}, which restores a fresh account and closes this one in {@link #setup},
     * under the lock. A fetch queued on the lock behind that swap then ran against the closed
     * account and failed. The fetch is still worth making, so it goes to whichever account is
     * signed in now. Null after a sign-out.
     */
    private PythonAppleAccount accountToFetchWith() {
        final PythonAppleService now = INSTANCE;
        if (now == this) {
            return this.account;
        }
        if (now == null) {
            Log.i(TAG, "Signed out while this fetch was waiting; skipping it");
            return null;
        }
        Log.i(TAG, "The account was replaced while this fetch was waiting; using the new one");
        return now.account;
    }

    public Observable<FetchResult> getLastReports(final List<AccessoryRequest> requests, final int hoursToGoBack) {
        return Observable.fromCallable(() -> {
            if (requests.isEmpty()) {
                return emptyResult();
            }

            return PythonLock.holding(() -> {
                final PythonAppleAccount fetchWith = this.accountToFetchWith();
                if (fetchWith == null) {
                    return emptyResult();
                }

                var py = Python.getInstance();
                var module = py.getModule(MODULE_MAIN);

                var returned = module.callAttr(
                        "getLastReports",
                        new Kwarg("account", fetchWith.getAccountObj()),
                        new Kwarg("idToAccessoryData", requests),
                        new Kwarg("hoursBack", hoursToGoBack)
                );

                if (returned == null) {
                    Log.e(TAG, "python call to getLastReports resulted in error (check python logs for details)");
                    throw new PythonAppleFindMyException("Error while retrieving last reports for account via python!");
                }

                tellAppleAnswered(answeredAbout(returned), true);
                return mapResults(returned);
            });
        }).subscribeOn(Schedulers.io());
    }

    public Observable<FetchResult> getReportsBetween(final List<AccessoryRequest> requests, final long startTimeUnixMS, final long endTimeUnixMS) {
        return Observable.fromCallable(() -> {
            if (requests.isEmpty()) {
                return emptyResult();
            }

            return PythonLock.holding(() -> {
                final PythonAppleAccount fetchWith = this.accountToFetchWith();
                if (fetchWith == null) {
                    return emptyResult();
                }

                var py = Python.getInstance();
                var module = py.getModule(MODULE_MAIN);

                var returned = module.callAttr(
                        "getReports",
                        new Kwarg("account", fetchWith.getAccountObj()),
                        new Kwarg("idToAccessoryData", requests),
                        new Kwarg("unixStartMs", startTimeUnixMS),
                        new Kwarg("unixEndMs", endTimeUnixMS)
                );

                if (returned == null) {
                    Log.e(TAG, "python call to getReports resulted in error (check python logs for details)");
                    throw new PythonAppleFindMyException("Error while retrieving time ranged reports for account via python!");
                }

                tellAppleAnswered(answeredAbout(returned),
                        endTimeUnixMS >= System.currentTimeMillis() - 60_000L);
                return mapResults(returned);
            });
        }).subscribeOn(Schedulers.io());
    }

    /**
     * One tag's reports for the widget: at most {@code maxRequests} sent, never a sign-in.
     *
     * <p>Blocks, and expects the caller to hold {@link PythonLock}: what it checks before the first
     * request has to stay true until that request is out.
     *
     * @param wholeRange         search every key of the period, rather than back to the first answer
     * @param needsLocalAnisette whether this session was signed in on this phone's own machine
     * @return null when nobody is signed in any more
     */
    @Nullable
    public LimitedFetch getReportsWithinLimits(
            final AccessoryRequest request, final int hoursBack, final boolean wholeRange,
            final int maxRequests, final boolean needsLocalAnisette) {
        final PythonAppleAccount fetchWith = this.accountToFetchWith();
        if (fetchWith == null) {
            return null;
        }

        final Map<PyObject, PyObject> answer = Python.getInstance().getModule(MODULE_MAIN).callAttr(
                "getReportsWithinLimits",
                new Kwarg("account", fetchWith.getAccountObj()),
                new Kwarg("idToAccessoryData", List.of(request)),
                new Kwarg("hoursBack", hoursBack),
                new Kwarg("wholeRange", wholeRange),
                new Kwarg("maxRequests", maxRequests),
                new Kwarg("needsLocalAnisette", needsLocalAnisette)).asMap();

        final PyObject reason = answer.get("reason");
        final PyObject result = answer.get("result");
        return new LimitedFetch(
                LimitedFetch.Reason.of(reason == null ? null : reason.toString()),
                answer.get("requestsSent").toInt(),
                result == null ? null : mapResults(result));
    }

    private static FetchResult emptyResult() {
        return new FetchResult(Collections.emptyMap(), Collections.emptyMap(),
                Set.of(), Set.of());
    }

    /**
     * Python returns a dict shaped:
     *   { beaconId: { "reports": [reportDict, ...], "updatedAccessoryJson": "<json>" } }
     *
     * We split it back into two parallel maps so callers can persist the updated
     * accessory JSON via the OwnedBeaconDao (Phase 3) while consuming reports as before.
     */
    private static FetchResult mapResults(final PyObject locationReportsResult) {
        Map<String, List<BeaconLocationReport>> results = new HashMap<>();
        Map<String, String> updatedAccessoryJson = new HashMap<>();
        Set<String> exhaustedWideSearch = new HashSet<>();
        Set<String> wideSearch = new HashSet<>();

        var mapBeaconIdToResult = locationReportsResult.asMap();
        for (var key : mapBeaconIdToResult.keySet()) {
            var perBeacon = mapBeaconIdToResult.get(key).asMap();

            var locationReportList = perBeacon.get("reports").asList();
            var updatedAccessory = perBeacon.get("updatedAccessoryJson");

            // Absent on any answer from an older bridge, which reads as "not exhausted" - the
            // cautious way round, since the consequence of a wrong true is the app quietly
            // giving up on somebody's tag.
            final var exhausted = perBeacon.get("exhaustedWideSearch");
            if (exhausted != null && exhausted.toBoolean()) {
                exhaustedWideSearch.add(key.toString());
            }

            // Absent on an older bridge, which reads as "not expensive" - so nothing is counted
            // against a tag on the strength of a field that was not there.
            final var wide = perBeacon.get("wideSearch");
            if (wide != null && wide.toBoolean()) {
                wideSearch.add(key.toString());
            }

            List<BeaconLocationReport> reports = new LinkedList<>();
            final int numReports = locationReportList.size();
            for (int i = 0; i < numReports; ++i) {
                var locationReportMap = locationReportList.get(i).asMap();

                final long publishedAt = locationReportMap.get("publishedAt").toLong();
                final String description = locationReportMap.get("description").toString();
                final long timestamp = locationReportMap.get("timestamp").toLong();
                final long confidence = locationReportMap.get("confidence").toLong();
                final double latitude = locationReportMap.get("latitude").toDouble();
                final double longitude = locationReportMap.get("longitude").toDouble();
                final long horizontalAccuracy = locationReportMap.get("horizontalAccuracy").toLong();
                final long status = locationReportMap.get("status").toLong();

                var locationReport = BeaconLocationReport.builder()
                        .publishedAt(publishedAt)
                        .description(description)
                        .timestamp(timestamp)
                        .confidence(confidence)
                        .latitude(latitude)
                        .longitude(longitude)
                        .horizontalAccuracy(horizontalAccuracy)
                        .status(status)
                        .build();

                reports.add(locationReport);
            }
            reports.sort(Comparator.comparingLong(BeaconLocationReport::getTimestamp));

            String beaconIdStr = key.toString();
            results.put(beaconIdStr, reports);
            if (updatedAccessory != null) {
                updatedAccessoryJson.put(beaconIdStr, updatedAccessory.toString());
            }
        }

        return new FetchResult(results, updatedAccessoryJson, exhaustedWideSearch, wideSearch);
    }
}
