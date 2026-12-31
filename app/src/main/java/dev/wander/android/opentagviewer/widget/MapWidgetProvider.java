package dev.wander.android.opentagviewer.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;

import dev.wander.android.opentagviewer.widget.RefreshRun.Outcome;
import dev.wander.android.opentagviewer.widget.RefreshRun.Result;

/**
 * Hears from the home screen about the map widgets.
 *
 * <p><b>Placing, resizing, a restart and an app update only redraw what is stored.</b> Android
 * decides when these arrive and some launchers repeat them, so none may cost a request to Apple.
 * Only {@link #REFRESH_TAPPED} may.
 *
 * <p>A broadcast has a few seconds, so drawing happens on another thread and fetching in a job.
 */
public class MapWidgetProvider extends AppWidgetProvider {
    private static final String TAG = MapWidgetProvider.class.getSimpleName();

    static final String REFRESH_TAPPED = "dev.wander.android.opentagviewer.widget.REFRESH_TAPPED";

    static Intent refreshIntent(final Context context, final int widgetId) {
        return new Intent(context, MapWidgetProvider.class)
                .setAction(REFRESH_TAPPED)
                .setData(MapWidgetViews.address("refresh", String.valueOf(widgetId)))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
    }

    @Override
    public void onReceive(final Context context, final Intent intent) {
        if (!REFRESH_TAPPED.equals(intent.getAction())) {
            super.onReceive(context, intent);
            return;
        }
        final int widgetId = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        this.finishLater(() -> refresh(context, widgetId));
    }

    private static void refresh(final Context context, final int widgetId) {
        final long now = SystemClock.elapsedRealtime();
        switch (MapWidgetJobs.judgeTap(context, widgetId, now)) {
            case ALREADY_ON_ITS_WAY:
                Log.d(TAG, "That refresh is already on its way");
                return;
            case ANOTHER_WIDGET_IS_FIRST:
                // One run for all widgets, and five minutes to the next. So this is what the tap
                // comes to, and it is said now rather than nothing.
                new MapWidgetStore(context).answered(widgetId, new Result(Outcome.WAIT,
                                System.currentTimeMillis() + AppleRequestGate.BETWEEN_RUNS_MS),
                        System.currentTimeMillis());
                break;
            case START:
            default:
                // Said before it starts, so that one that ends at once is not outlived by this.
                MapWidgets.TAPS.started(widgetId, now);
                if (!MapWidgetJobs.refreshNow(context, widgetId, now)) {
                    MapWidgets.TAPS.ended(widgetId, now);
                }
                break;
        }
        MapWidgets.draw(context, widgetId);
    }

    @Override
    public void onUpdate(final Context context, final AppWidgetManager manager, final int[] ids) {
        MapWidgetTriggers.watchWhatIsShown(context);
        this.finishLater(() -> {
            MapWidgetJobs.matchToSettings(context);
            for (final int id : ids) {
                MapWidgets.draw(context, id);
            }
        });
    }

    @Override
    public void onAppWidgetOptionsChanged(final Context context, final AppWidgetManager manager,
                                          final int widgetId, final Bundle options) {
        this.finishLater(() -> {
            final MapWidgetStore store = new MapWidgetStore(context);
            // Launchers also send this when nothing changed, after a restart for one. Only a real
            // change of size is somebody's doing, and only that may download tiles.
            final String before = store.sizes(widgetId);
            final boolean resized = before != null
                    && !before.equals(WidgetSizes.of(options).toString());
            MapWidgets.draw(context, widgetId);
            if (resized) {
                MapWidgetJobs.loadMapsOf(context, widgetId);
            }
        });
    }

    @Override
    public void onDeleted(final Context context, final int[] ids) {
        final MapWidgetStore store = new MapWidgetStore(context);
        for (final int id : ids) {
            store.forget(id);
            MapWidgetJobs.cancelRefreshOf(context, id);
        }
        MapWidgetJobs.matchToSettings(context);
    }

    @Override
    public void onDisabled(final Context context) {
        MapWidgetJobs.cancelAll(context);
    }

    private void finishLater(@NonNull final Runnable work) {
        final PendingResult result = this.goAsync();
        MapWidgets.inBackground(() -> Patient.toTheEnd(work, () -> {
            // Null when a test calls the receiver itself instead of sending a broadcast.
            if (result != null) {
                result.finish();
            }
        }));
    }
}
