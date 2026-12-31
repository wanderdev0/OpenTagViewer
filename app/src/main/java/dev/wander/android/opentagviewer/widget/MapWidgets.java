package dev.wander.android.opentagviewer.widget;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.util.SizeF;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import dev.wander.android.opentagviewer.R;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The map widgets on the home screen: which there are, and putting new pictures into them.
 *
 * <p><b>Nothing here asks Apple anything.</b> A redraw reads the database. Only
 * {@link MapWidgetRefresh} fetches.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MapWidgets {
    private static final String TAG = MapWidgets.class.getSimpleName();

    /** Redraws that download nothing. Quick, and one after the other. */
    private static final ScheduledExecutorService DRAWING =
            Executors.newSingleThreadScheduledExecutor(task -> new Thread(task, "map-widgets"));

    /** Guarded by this class. */
    @Nullable
    private static ScheduledFuture<?> nextRedraw;

    /** One picture at a time, whichever thread: together they could need a lot of memory. */
    private static final Object DRAWING_ONE = new Object();

    private static final Object HANDING_OVER = new Object();
    /** Counts how often tags were taken away. Guarded by {@link #HANDING_OVER}. */
    private static int removals;

    /** Which widgets say "Updating". */
    static final RefreshTaps TAPS = new RefreshTaps();

    /** Those on the home screen now. */
    public static int[] ids(final Context context) {
        final AppWidgetManager manager = AppWidgetManager.getInstance(context);
        // There is none on a device without widgets, such as a television.
        return manager == null ? new int[0]
                : manager.getAppWidgetIds(new ComponentName(context, MapWidgetProvider.class));
    }

    /** Redraw every widget from what is stored, soon and off this thread. */
    public static void redrawAll(@NonNull final Context context) {
        redrawAll(context, 0L);
    }

    /** As {@link #redrawAll(Context)}, but not before a while. Of several, the earliest counts. */
    static synchronized void redrawAll(final Context context, final long delayMs) {
        if (nextRedraw != null && !nextRedraw.isDone()
                && nextRedraw.getDelay(TimeUnit.MILLISECONDS) > 0
                && nextRedraw.getDelay(TimeUnit.MILLISECONDS) <= delayMs) {
            return;
        }
        if (nextRedraw != null) {
            nextRedraw.cancel(false);
        }
        final Context app = context.getApplicationContext();
        nextRedraw = DRAWING.schedule(() -> {
            for (final int id : ids(app)) {
                draw(app, id);
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    static void inBackground(final Runnable work) {
        DRAWING.execute(work);
    }

    /**
     * Take what the widgets show off the home screen now, then draw what is left.
     *
     * <p>For tags that were removed or erased. In two steps because drawing takes a moment, and
     * reading the database can fail, and neither may leave a position up that somebody deleted.
     */
    static void tagsWereRemoved(@NonNull final Context context) {
        clear(context, R.string.map_widget_updating);
    }

    /** The same for somebody who has signed out, from wherever in the app. */
    static void somebodySignedOut(@NonNull final Context context) {
        clear(context, R.string.map_widget_sign_in);
    }

    private static void clear(final Context context, @StringRes final int status) {
        final Context app = context.getApplicationContext();
        try {
            // Made before the lock is taken, because their words are looked up in the settings.
            final Map<Integer, RemoteViews> blank = new LinkedHashMap<>();
            for (final int id : ids(app)) {
                blank.put(id, drawing(app, id).blank(status));
            }
            synchronized (HANDING_OVER) {
                // A redraw that read the old tags and is still drawing them finds this changed.
                removals++;
                blank.forEach(AppWidgetManager.getInstance(app)::updateAppWidget);
            }
        } catch (final RuntimeException e) {
            // Not passed on. An erase is done by now and must not be reported as if it were not,
            // and whoever watches the sign-in has to go on watching.
            Log.e(TAG, "Could not clear the widgets; drawing them again instead", e);
        }
        redrawAll(app);
    }

    /** Everything was erased. Returns once no widget shows any of it. */
    public static void everythingWasErased(@NonNull final Context context) {
        new MapWidgetStore(context).forgetTags();
        tagsWereRemoved(context);
    }

    /** As {@link #redrawAll(Context, long)}, but one that an earlier redraw does not stand in for. */
    static void alsoRedrawAllIn(final Context context, final long delayMs) {
        final Context app = context.getApplicationContext();
        DRAWING.schedule(() -> redrawAll(app), delayMs, TimeUnit.MILLISECONDS);
    }

    private static MapWidgetDrawing drawing(final Context context, final int widgetId) {
        return new MapWidgetDrawing(context, widgetId, new MapWidgetStore(context).settings(widgetId));
    }

    private static int removals() {
        synchronized (HANDING_OVER) {
            return removals;
        }
    }

    /**
     * Download what this widget's map needs, then draw it. For a job, which may take its time.
     *
     * <p>The download holds no lock, so no broadcast and no other widget waits for it.
     */
    static void drawWithItsMap(@NonNull final Context context, final int widgetId,
                               final Tiles.Use use, final BooleanSupplier isStopped) {
        final Context app = context.getApplicationContext();
        final int before = removals();
        Patient.toTheEnd(() -> drawing(app, widgetId).bringInTheMap(
                WidgetSizes.of(AppWidgetManager.getInstance(app).getAppWidgetOptions(widgetId)), use,
                () -> isStopped.getAsBoolean() || removals() != before),
                () -> draw(app, widgetId));
    }

    /** Draw one widget from what is on this phone and hand it to the home screen. */
    static void draw(@NonNull final Context context, final int widgetId) {
        final Context app = context.getApplicationContext();
        final AppWidgetManager manager = AppWidgetManager.getInstance(app);

        synchronized (DRAWING_ONE) {
            final int removalsBefore = removals();
            final List<SizeF> sizes = WidgetSizes.of(manager.getAppWidgetOptions(widgetId));
            final MapWidgetDrawing drawing = drawing(app, widgetId);
            final long updatingFor = TAPS.updatingFor(widgetId, SystemClock.elapsedRealtime());
            final MapWidgetDrawing.Drawn shown;
            try {
                MapWidgetDrawing.Drawn drawn = drawing.draw(sizes, updatingFor, 1);
                try {
                    if (!handOver(manager, widgetId, drawn.getViews(), removalsBefore)) {
                        return;
                    }
                } catch (final IllegalArgumentException tooLarge) {
                    // The limit is Android's own and not written down everywhere the same.
                    Log.w(TAG, "The home screen refused the picture; drawing a smaller one", tooLarge);
                    drawn = drawing.draw(sizes, updatingFor, 0.4);
                    if (!handOver(manager, widgetId, drawn.getViews(), removalsBefore)) {
                        return;
                    }
                }
                shown = drawn;
            } catch (final RuntimeException | OutOfMemoryError e) {
                Log.e(TAG, "Could not draw widget " + widgetId, e);
                handOver(manager, widgetId,
                        drawing.blank(R.string.map_widget_open_the_app), removalsBefore);
                return;
            }
            // Out of reach of the catch above: the picture is up, and nothing here may undo that.
            new MapWidgetStore(app).drawn(widgetId, sizes.toString(), shown.getTagIds());
            if (shown.getStatus().getExpires() > 0) {
                MapWidgetJobs.redrawAt(app, shown.getStatus().getExpires());
            }
        }
    }

    /** Unless tags were removed since this drawing began: a newer one is on its way then. */
    private static boolean handOver(final AppWidgetManager manager, final int widgetId,
                                    final RemoteViews views, final int removalsBefore) {
        synchronized (HANDING_OVER) {
            if (removals != removalsBefore) {
                return false;
            }
            manager.updateAppWidget(widgetId, views);
            return true;
        }
    }
}
