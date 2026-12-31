package dev.wander.android.opentagviewer.widget;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.PersistableBundle;
import android.util.Log;

import java.util.concurrent.TimeUnit;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The widgets' work that outlasts a tap or a broadcast.
 *
 * <p>Android's own scheduler, so no new dependency. The ids are fixed, and there is one job of each
 * kind for all widgets: scheduling a second replaces the first.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class MapWidgetJobs {
    private static final String TAG = MapWidgetJobs.class.getSimpleName();

    /** Never change these: an update of the app finds jobs the last version left. */
    static final int REFRESH = 7101;
    static final int AUTOMATIC_REFRESH = 7102;
    static final int LOAD_MAPS = 7103;
    static final int REDRAW = 7104;

    static final String WIDGET_ID = "widgetId";
    /** When the refresh was tapped, since boot. */
    static final String TAPPED_AT = "tappedAt";
    private static final String AT = "at";

    /**
     * What a tap means now. A refresh that is waiting or running is left alone, because starting
     * another would stop it halfway through its tags. Unless it is too old to be waited for.
     */
    static RefreshTaps.Tap judgeTap(final Context context, final int widgetId, final long now) {
        final JobInfo pending = scheduler(context).getPendingJob(REFRESH);
        return pending == null ? RefreshTaps.judge(widgetId, null, 0L, now)
                : RefreshTaps.judge(widgetId, pending.getExtras().getInt(WIDGET_ID),
                        pending.getExtras().getLong(TAPPED_AT), now);
    }

    /** Somebody tapped a refresh button. False when Android will not run it. */
    static boolean refreshNow(final Context context, final int widgetId, final long tappedAt) {
        final PersistableBundle extras = new PersistableBundle();
        extras.putInt(WIDGET_ID, widgetId);
        extras.putLong(TAPPED_AT, tappedAt);
        if (!scheduleAtOnce(context, REFRESH, extras)) {
            return false;
        }
        // For when "Updating" has had its time. Beside the job that every drawing of it asks for,
        // because whatever keeps Android from running the refresh keeps it from that one too.
        MapWidgets.alsoRedrawAllIn(context, RefreshTaps.LONGEST_MS + 1_000L);
        return true;
    }

    /** That widget is gone. Its refresh would otherwise run with the settings of a new one. */
    static void cancelRefreshOf(final Context context, final int widgetId) {
        final JobInfo pending = scheduler(context).getPendingJob(REFRESH);
        if (pending != null && pending.getExtras().getInt(WIDGET_ID) == widgetId) {
            scheduler(context).cancel(REFRESH);
        }
    }

    private static boolean scheduleAtOnce(
            final Context context, final int id, final PersistableBundle extras) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && schedule(context,
                job(context, id).setExtras(extras).setExpedited(true))) {
            return true;
        }
        return schedule(context, job(context, id).setExtras(extras).setOverrideDeadline(0));
    }

    /**
     * Download the maps of these widgets, because of something a person has just done: placed one,
     * changed or resized it, or left the app.
     */
    static void loadMapsOf(final Context context, final int... widgetIds) {
        if (widgetIds.length == 0) {
            return;
        }
        final MapWidgetStore store = new MapWidgetStore(context);
        for (final int id : widgetIds) {
            store.wantTiles(id, true);
        }
        schedule(context, job(context, LOAD_MAPS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY));
    }

    /** Redraw when a time on the status line has passed. The earliest one asked for counts. */
    static void redrawAt(final Context context, final long at) {
        final long now = System.currentTimeMillis();
        final JobInfo pending = scheduler(context).getPendingJob(REDRAW);
        final long already = pending == null ? 0L : pending.getExtras().getLong(AT);
        if (already > now && already <= at) {
            return;
        }
        final long wait = Math.max(1_000L, at - now);
        final PersistableBundle extras = new PersistableBundle();
        extras.putLong(AT, at);
        schedule(context, job(context, REDRAW).setExtras(extras).setMinimumLatency(wait)
                .setOverrideDeadline(wait + TimeUnit.MINUTES.toMillis(1)));
    }

    /**
     * Match the automatic refresh to what the widgets on the home screen ask for: one job at the
     * shortest interval chosen, or none.
     */
    static void matchToSettings(final Context context) {
        final MapWidgetStore store = new MapWidgetStore(context);
        int shortest = 0;
        for (final int id : MapWidgets.ids(context)) {
            final int hours = store.settings(id).getRefreshHours();
            if (hours > 0 && (shortest == 0 || hours < shortest)) {
                shortest = hours;
            }
        }
        if (shortest == 0) {
            scheduler(context).cancel(AUTOMATIC_REFRESH);
            return;
        }
        final long every = TimeUnit.HOURS.toMillis(shortest);
        final JobInfo pending = scheduler(context).getPendingJob(AUTOMATIC_REFRESH);
        if (pending != null && pending.getIntervalMillis() == every) {
            // Left alone: scheduling it again would start its interval over.
            return;
        }
        final JobInfo.Builder job = job(context, AUTOMATIC_REFRESH)
                // Within the last fifth of each interval, so that two are never close together.
                .setPeriodic(every, every / 5)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            job.setRequiresBatteryNotLow(true);
        }
        schedule(context, job);
    }

    static void cancelAll(final Context context) {
        for (final int id : new int[]{REFRESH, AUTOMATIC_REFRESH, LOAD_MAPS, REDRAW}) {
            scheduler(context).cancel(id);
        }
    }

    private static JobInfo.Builder job(final Context context, final int id) {
        return new JobInfo.Builder(id, new ComponentName(context, MapWidgetJobService.class));
    }

    private static boolean schedule(final Context context, final JobInfo.Builder job) {
        try {
            // build() refuses what it does not like by throwing, as schedule() does.
            return scheduler(context).schedule(job.build()) == JobScheduler.RESULT_SUCCESS;
        } catch (final IllegalStateException | IllegalArgumentException e) {
            // Too many jobs, or a phone maker's own rule. The widget goes without this once.
            Log.w(TAG, "Android would not take one of the widget's jobs", e);
            return false;
        }
    }

    private static JobScheduler scheduler(final Context context) {
        return context.getSystemService(JobScheduler.class);
    }
}
