package dev.wander.android.opentagviewer.python;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.function.Consumer;

/** The widget restores an account of its own, and must not get in the way of the map's or a sign-out. */
public class WhoseAccountIsInUseTest {

    private final List<PythonAppleAccount> closed = Collections.synchronizedList(new ArrayList<>());
    private final Consumer<PythonAppleAccount> forReal = PythonAppleService.closing;

    @After
    public void closeForRealAgain() {
        this.nobodyIsSignedIn();
        PythonAppleService.closing = this.forReal;
    }

    @Before
    public void nobodyIsSignedIn() {
        PythonAppleService.closing = this.closed::add;
        PythonAppleService.INSTANCE = null;
        PythonAppleService.setOnAppleAnswered((ids, upToNow) -> { });
    }

    private static PythonAppleAccount account() {
        return new PythonAppleAccount(null);
    }

    @Test
    public void theMapsAccountStays() {
        final PythonAppleAccount map = account();
        PythonAppleService.setup(map);
        final PythonAppleAccount widget = account();
        PythonAppleService.setupUnlessSignedIn(widget);

        assertSame(map, PythonAppleService.getInstance().getAccount());
        assertEquals("the one not used is closed", List.of(widget), this.closed);
    }

    /** Checked and set in one step, so it stays also when both finish at the same moment. */
    @Test
    public void alsoWhenBothAreReadyAtOnce() throws Exception {
        for (int i = 0; i < 3_000; i++) {
            PythonAppleService.INSTANCE = null;
            final PythonAppleAccount map = account();
            final CyclicBarrier together = new CyclicBarrier(2);
            final Thread widget = new Thread(() -> {
                await(together);
                PythonAppleService.setupUnlessSignedIn(account());
            });
            widget.start();
            await(together);
            PythonAppleService.setup(map);
            widget.join();
            assertSame("round " + i, map, PythonAppleService.getInstance().getAccount());
        }
    }

    private static void await(final CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (final Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    public void anAccountRestoredDuringASignOutIsLetGo() {
        final PythonAppleAccount restored = account();
        PythonAppleService.setupUnlessSignedIn(restored);
        PythonAppleService.forget(restored);

        assertNull(PythonAppleService.getInstance());
    }

    @Test
    public void butNotTheOneThatTookItsPlace() {
        final PythonAppleAccount next = account();
        PythonAppleService.setup(next);
        PythonAppleService.forget(account());

        assertSame(next, PythonAppleService.getInstance().getAccount());
    }

    @Test
    public void aListenerThatFailsDoesNotFailTheFetch() {
        PythonAppleService.setOnAppleAnswered((ids, upToNow) -> {
            throw new IllegalStateException("the disk is full");
        });
        PythonAppleService.tellAppleAnswered(Set.of("a tag"), true);
    }

    @Test
    public void silenceIsNotReportedAsAnAnswer() {
        final List<Set<String>> heard = new ArrayList<>();
        PythonAppleService.setOnAppleAnswered((ids, upToNow) -> heard.add(ids));
        PythonAppleService.tellAppleAnswered(Set.of(), true);
        PythonAppleService.tellAppleAnswered(Set.of("a tag"), true);

        assertEquals(List.of(Set.of("a tag")), heard);
    }
}
