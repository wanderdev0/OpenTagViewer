package dev.wander.android.opentagviewer.widget;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.os.SystemClock;
import android.util.Log;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import dev.wander.android.opentagviewer.widget.AppleRequestGate.Trigger;
import dev.wander.android.opentagviewer.widget.RefreshRun.Result;

/** Runs {@link MapWidgetJobs}. */
public class MapWidgetJobService extends JobService {
    private static final String TAG = MapWidgetJobService.class.getSimpleName();

    /** One thread, so a tap and the automatic refresh cannot run at the same time. */
    private static final ExecutorService RUNS = Executors.newSingleThreadExecutor(
            task -> new Thread(task, "map-widget-jobs"));

    private final Map<Integer, AtomicBoolean> stopped = new ConcurrentHashMap<>();

    @Override
    public boolean onStartJob(final JobParameters job) {
        final AtomicBoolean stop = new AtomicBoolean();
        this.stopped.put(job.getJobId(), stop);
        RUNS.execute(() -> {
            Patient.toTheEnd(() -> this.work(job, stop), () -> this.jobFinished(job, false));
        });
        return true;
    }

    /**
     * Android wants its time back. The run sees this before its next request and ends there.
     *
     * <p>Not rescheduled: what was sent is paid for, and a run that starts over by itself is one
     * nobody asked for.
     */
    @Override
    public boolean onStopJob(final JobParameters job) {
        final AtomicBoolean stop = this.stopped.get(job.getJobId());
        if (stop != null) {
            stop.set(true);
        }
        if (job.getJobId() == MapWidgetJobs.REFRESH) {
            MapWidgets.TAPS.ended(job.getExtras().getInt(MapWidgetJobs.WIDGET_ID),
                    job.getExtras().getLong(MapWidgetJobs.TAPPED_AT));
            MapWidgets.redrawAll(this);
        }
        return false;
    }

    private void work(final JobParameters job, final AtomicBoolean stop) {
        switch (job.getJobId()) {
            case MapWidgetJobs.REFRESH:
                this.refresh(job.getExtras().getInt(MapWidgetJobs.WIDGET_ID),
                        job.getExtras().getLong(MapWidgetJobs.TAPPED_AT), stop);
                break;
            case MapWidgetJobs.AUTOMATIC_REFRESH:
                new MapWidgetRefresh(this, stop::get).run(Trigger.AUTOMATIC, 0);
                this.drawAll();
                break;
            case MapWidgetJobs.LOAD_MAPS:
                this.loadMaps(stop);
                break;
            case MapWidgetJobs.REDRAW:
            default:
                this.drawAll();
                break;
        }
    }

    private void refresh(final int widgetId, final long tappedAt, final AtomicBoolean stop) {
        final boolean isGone = IntStream.of(MapWidgets.ids(this)).noneMatch(id -> id == widgetId);
        if (isGone || RefreshTaps.isTooOld(tappedAt, SystemClock.elapsedRealtime())) {
            Log.i(TAG, "Dropping a refresh nobody is waiting for any more");
            this.drawAll();
            return;
        }
        // Known already, unless the process that was tapped has died since.
        MapWidgets.TAPS.started(widgetId, tappedAt);
        Patient.toTheEnd(() -> {
            final Result result = new MapWidgetRefresh(this, stop::get).run(Trigger.MANUAL, widgetId);
            new MapWidgetStore(this).answered(widgetId, result, System.currentTimeMillis());
        }, () -> MapWidgets.TAPS.ended(widgetId, tappedAt));

        // The answer first, and what may take long after it. Also when Apple was not asked: the
        // button loads the map too.
        this.drawAll();
        MapWidgets.drawWithItsMap(this, widgetId, Tiles.Use.FRESH, stop::get);
    }

    private void loadMaps(final AtomicBoolean stop) {
        final MapWidgetStore store = new MapWidgetStore(this);
        for (final int id : MapWidgets.ids(this)) {
            if (store.wantsTiles(id) && !stop.get()) {
                store.wantTiles(id, false);
                MapWidgets.drawWithItsMap(this, id, Tiles.Use.COMPLETE, stop::get);
            }
        }
    }

    private void drawAll() {
        for (final int id : MapWidgets.ids(this)) {
            MapWidgets.draw(this, id);
        }
    }
}
