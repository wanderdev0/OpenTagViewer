package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.plugins.RxJavaPlugins;
import io.reactivex.rxjava3.schedulers.Schedulers;

/** The widget has one thread for its jobs. This is what gives it back. */
public class PatientTest {

    @Before
    public void keepItQuiet() {
        // Only so that the errors thrown here on purpose do not fill the log.
        RxJavaPlugins.setErrorHandler(error -> { });
    }

    @After
    public void putItBack() {
        RxJavaPlugins.reset();
    }

    /** What happened on Android 7: RxJava does not pass this on, and the wait had no end. */
    @Test
    public void aStreamThatDiesWithoutAWordIsNotWaitedForForever() throws Exception {
        final Observable<Boolean> dies = Observable.<Boolean>fromCallable(() -> {
            throw new NoClassDefFoundError("java/time/OffsetDateTime");
        }).subscribeOn(Schedulers.io());

        final ExecutorService jobs = Executors.newSingleThreadExecutor(task -> {
            final Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        });
        final Future<Boolean> gaveUp = jobs.submit(() -> {
            try {
                Patient.first(dies, 200);
                return false;
            } catch (final RuntimeException expected) {
                return true;
            }
        });
        assertTrue(gaveUp.get(5, TimeUnit.SECONDS));
        assertEquals("and the next job runs", "next",
                jobs.submit(() -> "next").get(5, TimeUnit.SECONDS));
    }

    @Test
    public void anAnswerInTimeIsTheAnswer() {
        assertEquals("yes", Patient.call(() -> "yes", 5_000));
    }

    @Test(timeout = 10_000)
    public void workThatHangsIsLeftBehind() {
        final CountDownLatch never = new CountDownLatch(1);
        try {
            Patient.call(() -> {
                never.await();
                return "too late";
            }, 100);
            fail("it waited");
        } catch (final RuntimeException expected) {
            never.countDown();
        }
    }

    /** Interrupted, a check of Apple's library says "no" and local Anisette is off for the app. */
    @Test(timeout = 10_000)
    public void workThatIsLeftBehindIsNotInterruptedAndItsAnswerIsNotLost() throws Exception {
        final CountDownLatch goOn = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<String> late = new AtomicReference<>();
        final Observable<String> restore = Observable.fromCallable(() -> {
            goOn.await();
            return "an account to close";
        }).subscribeOn(Schedulers.io());
        try {
            Patient.first(restore, 100, answer -> {
                late.set(answer);
                done.countDown();
            });
            fail("it waited");
        } catch (final RuntimeException expected) {
            goOn.countDown();
        }
        assertTrue("it was interrupted, or its answer was dropped", done.await(3, TimeUnit.SECONDS));
        assertEquals("an account to close", late.get());
    }

    @Test
    public void anErrorIsTheEndOfAJobAndNotOfTheThread() throws Exception {
        final ExecutorService jobs = Executors.newSingleThreadExecutor();
        final AtomicInteger finished = new AtomicInteger();
        final Thread[] ranOn = new Thread[2];
        for (int i = 0; i < 2; i++) {
            final int job = i;
            jobs.execute(() -> Patient.toTheEnd(() -> {
                ranOn[job] = Thread.currentThread();
                throw new OutOfMemoryError("a picture too many");
            }, finished::incrementAndGet));
        }
        jobs.shutdown();
        assertTrue(jobs.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals("Android was told both are over", 2, finished.get());
        assertEquals(ranOn[0], ranOn[1]);
        assertFalse(ranOn[0] == null);
    }
}
