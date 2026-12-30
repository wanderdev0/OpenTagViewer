package dev.wander.android.opentagviewer.ui.maps;

import java.util.UUID;

/**
 * Remembers that a map was being started, so a map that kills the process is not started again on
 * every launch.
 *
 * <p>{@code MapsActivity} is the home screen and builds the map as it opens. A crash in a map's
 * native code or on its render thread is not an exception that screen could catch, so without this
 * the app would die on every launch and Settings, where another map can be chosen, would be out of
 * reach.
 *
 * <p>The record is written before the map starts and removed once it has drawn. One still there at
 * the next launch means the process died in between, and that launch opens another map. This is
 * {@code NativeLoadGuard} for something that finishes later instead of returning, hence
 * {@link #started} and {@link #finished} where that one has {@code around}.
 *
 * <p>The record names the attempt: only one for the same map, app version and library version
 * counts, so an update of either tries once more. It also names the start, because two screens can
 * each have a map and swap places: the one that leaves must not remove the record of the other. And it
 * names the process, because a start that is still going on in this one has not crashed: the history
 * screen can open before the map beneath it has drawn.
 *
 * <p>Plain Java, so the decision is tested on the JVM.
 */
final class MapStartGuard {

    /** Where the record lives. A write has to be on disk when {@link #set} returns. */
    interface Store {
        /** The recorded attempt, or null if there is none. */
        String get();

        void set(String attempt);

        void clear();
    }

    private final Store store;
    private final String attempt;
    private final String inThisProcess;
    private final String thisStart;

    /** @param process anything that is different in every process */
    MapStartGuard(final Store store, final String attempt, final String process) {
        this.store = store;
        this.attempt = attempt;
        this.inThisProcess = attempt + "#" + process + "#";
        this.thisStart = this.inThisProcess + UUID.randomUUID();
    }

    static String attemptFor(final String provider, final int appVersionCode, final String libraryVersion) {
        return provider + "/" + appVersionCode + "/" + libraryVersion;
    }

    /** Whether an earlier process started this exact map and never got as far as drawing it. */
    boolean previousStartCrashed() {
        final String recorded = this.store.get();
        if (recorded == null) {
            return false;
        }
        if (recorded.startsWith(this.attempt + "#")) {
            return !recorded.startsWith(this.inThisProcess);
        }
        // The app or the library has changed since.
        this.store.clear();
        return false;
    }

    void started() {
        if (!this.thisStart.equals(this.store.get())) {
            this.store.set(this.thisStart);
        }
    }

    /** The map has drawn, or the user left before it could. */
    void finished() {
        if (this.thisStart.equals(this.store.get())) {
            this.store.clear();
        }
    }

    /** Remove the record so the map is tried again. Returns whether there was one. */
    boolean forget() {
        final boolean crashed = this.previousStartCrashed();
        this.store.clear();
        return crashed;
    }
}
