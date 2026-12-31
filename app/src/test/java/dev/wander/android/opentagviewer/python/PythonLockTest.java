package dev.wander.android.opentagviewer.python;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/** The widget's way in: at once, or not at all. */
public class PythonLockTest {

    @Test
    public void nobodyIsInThere() throws Exception {
        assertEquals("done", PythonLock.holdingIfFree(() -> {
            assertTrue(PythonLock.isBusy());
            return "done";
        }));
        assertFalse(PythonLock.isBusy());
    }

    @Test
    public void somebodyIsAndTheWorkIsNotDoneLaterEither() throws Exception {
        final CountDownLatch holding = new CountDownLatch(1);
        final CountDownLatch letGo = new CountDownLatch(1);
        final Thread fetch = inBackground(() -> PythonLock.holding(() -> {
            holding.countDown();
            letGo.await();
            return null;
        }));
        holding.await();

        final AtomicBoolean fetchedAgain = new AtomicBoolean();
        final Thread widget = inBackground(() -> PythonLock.holdingIfFree(() -> {
            fetchedAgain.set(true);
            return "done";
        }));
        widget.join(5_000);
        final boolean waited = widget.isAlive();

        letGo.countDown();
        fetch.join();
        widget.join();
        assertFalse("it stood in line", waited);
        assertFalse("the same fetch was made twice", fetchedAgain.get());
        assertFalse(PythonLock.isBusy());
    }

    private static Thread inBackground(final Callable<?> work) {
        final Thread thread = new Thread(() -> {
            try {
                work.call();
            } catch (final Exception e) {
                throw new AssertionError(e);
            }
        });
        thread.start();
        return thread;
    }

    @Test
    public void aFailureLetsGo() {
        try {
            PythonLock.holdingIfFree(() -> {
                throw new IllegalStateException("no");
            });
        } catch (final Exception expected) {
            assertEquals("no", expected.getMessage());
        }
        assertFalse(PythonLock.isBusy());
    }
}
