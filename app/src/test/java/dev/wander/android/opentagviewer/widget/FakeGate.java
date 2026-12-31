package dev.wander.android.opentagviewer.widget;

/** A phone's clocks and its preferences file, for {@link AppleRequestGate} on the JVM. */
final class FakeGate implements AppleRequestGate.Clock, AppleRequestGate.Store {
    static final long MINUTE = 60_000L;
    static final long HOUR = 60 * MINUTE;

    long wall = 1_800_000_000_000L;
    long sinceBoot = 5 * HOUR;
    int boot = 7;

    String record;
    boolean diskIsFull;
    int writes;

    /** As a new process would make it: nothing but the file is carried over. */
    AppleRequestGate gate() {
        return new AppleRequestGate(this, this);
    }

    /** Time passes, awake or asleep. */
    void pass(final long millis) {
        this.wall += millis;
        this.sinceBoot += millis;
    }

    void restart(final long offFor) {
        this.wall += offFor;
        this.sinceBoot = 20_000L;
        this.boot++;
    }

    @Override
    public long wallMillis() {
        return this.wall;
    }

    @Override
    public long sinceBootMillis() {
        return this.sinceBoot;
    }

    @Override
    public int bootCount() {
        return this.boot;
    }

    @Override
    public String read() {
        return this.record;
    }

    @Override
    public boolean write(final String written) {
        if (this.diskIsFull) {
            return false;
        }
        this.record = written;
        this.writes++;
        return true;
    }
}
