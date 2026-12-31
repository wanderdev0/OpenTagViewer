package dev.wander.android.opentagviewer.widget;

import android.util.Log;

import androidx.annotation.NonNull;

import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import io.reactivex.rxjava3.subjects.ReplaySubject;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Waiting for an answer from the widget's few threads, but not forever.
 *
 * <p><b>A stream can end without telling anybody.</b> RxJava passes exceptions on, but not a
 * {@code LinkageError} or an out-of-memory error: those go to the thread they happened on, and
 * whoever is in {@code blockingFirst()} waits for good. There is one thread for all of the widget's
 * jobs, so that would be the last refresh, automatic refresh and redraw until the process ends.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class Patient {
    private static final String TAG = Patient.class.getSimpleName();

    /** For the database and the settings, which answer in milliseconds. */
    static final long READING_MS = 20_000L;
    /** For what starts Python, Anisette or the emulated Mac first. */
    static final long STARTING_MS = 90_000L;

    static <T> T first(@NonNull final Observable<T> source) {
        return first(source, READING_MS);
    }

    static <T> T first(@NonNull final Observable<T> source, final long atMostMs) {
        return first(source, atMostMs, late -> { });
    }

    /**
     * Wait for this, and leave it alone if the wait is over first.
     *
     * <p>A plain timeout would interrupt it. In the middle of asking whether Apple's library works
     * on this phone, that reads as "it does not", and turns local Anisette off for the whole app.
     *
     * @param tooLate what to do with an answer that still comes afterwards
     */
    static <T> T first(@NonNull final Observable<T> source, final long atMostMs,
                       @NonNull final Consumer<T> tooLate) {
        // Between the two: what stops listening here does not reach what is working there.
        final ReplaySubject<T> answer = ReplaySubject.create();
        source.subscribe(answer);
        try {
            return answer.timeout(atMostMs, TimeUnit.MILLISECONDS).blockingFirst();
        } catch (final RuntimeException e) {
            answer.subscribe(tooLate::accept, failedAnyway -> { });
            throw e;
        }
    }

    /** Do this elsewhere and wait for it. It goes on there if the wait is over first. */
    static <T> T call(@NonNull final Callable<T> work, final long atMostMs) {
        return first(Observable.fromCallable(work).subscribeOn(Schedulers.io()), atMostMs);
    }

    static void done(@NonNull final Completable work) {
        first(work.toSingleDefault(Boolean.TRUE).toObservable());
    }

    /**
     * Run a job or a broadcast to its end, whatever happens in it.
     *
     * <p>Catches errors too. One that got out would end the thread and with it the app, for a
     * picture on the home screen; and Android would never hear that the job is over.
     */
    static void toTheEnd(@NonNull final Runnable work, @NonNull final Runnable end) {
        try {
            work.run();
        } catch (final Throwable e) {
            Log.e(TAG, "The widget's work failed", e);
        } finally {
            end.run();
        }
    }
}
