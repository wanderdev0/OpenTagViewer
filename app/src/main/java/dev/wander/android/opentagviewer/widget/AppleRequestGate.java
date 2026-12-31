package dev.wander.android.opentagviewer.widget;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Whether a widget may ask Apple anything now, and how much.
 *
 * <p>One for all widgets: the refresh button and the automatic refresh both come through here. The
 * numbers are far below what the open map sends (one request per tag per minute), because a widget
 * asks with nobody watching and Apple publishes no limit. Too many requests is how an account gets
 * flagged. See AGENTS.md rule 26.
 *
 * <p><b>Everything is on disk before it is spent.</b> A run and each tag's largest possible cost
 * are written first and corrected down afterwards, so a process killed in between has paid too
 * much rather than nothing. If the write fails, nothing may be sent.
 *
 * <p><b>Time here is not the phone's clock</b>, which can be set back and forth. It moves with the
 * time since boot, which cannot, and only across a restart with the wall clock, never backwards.
 * So setting the clock back neither opens a window early nor keeps one shut for longer than it is,
 * and setting it forward opens none until the next restart. Forward and then a restart does: the
 * time a phone was off can only be read off its clock. That takes somebody who means to.
 */
public final class AppleRequestGate {
    private static final String TAG = AppleRequestGate.class.getSimpleName();

    static final int MAX_PER_TAG = 3;
    static final int MAX_PER_RUN = 20;
    static final int MAX_PER_DAY = 100;
    /** Below {@link #MAX_PER_DAY}, so automatic runs cannot use up the refresh button. */
    static final int MAX_PER_DAY_AUTOMATIC = 70;

    private static final long MINUTE = 60_000L;
    static final long BETWEEN_RUNS_MS = 5 * MINUTE;
    static final long DAY_MS = 24 * 60 * MINUTE;
    static final long[] PAUSES_MS = {60 * MINUTE, 4 * 60 * MINUTE, DAY_MS};

    /** One lock for every instance, because they all share one record. */
    private static final Object LOCK = new Object();

    public enum Trigger { MANUAL, AUTOMATIC }

    public enum Refusal {
        /** The last run was less than five minutes ago. */
        TOO_SOON,
        /** The rolling 24 hours are used up. */
        DAILY_LIMIT,
        /** Apple declined, and this is the wait for it. */
        PAUSED,
        /** Apple refused this session. Only the app can fix that. */
        NEEDS_SIGN_IN,
        /** The record cannot be written, so nothing could be counted. */
        CANNOT_RECORD
    }

    /** How a run ended, as far as the next one is concerned. */
    public enum Ending { SUCCESS, NEEDS_SIGN_IN, DECLINED, NOTHING_LEARNED }

    public interface Clock {
        long wallMillis();

        /** Time since boot, sleep included. */
        long sinceBootMillis();

        /** A number that changes at every boot. */
        int bootCount();
    }

    /** Where the record is kept. */
    public interface Store {
        @Nullable
        String read();

        /** Write it durably, and say whether that worked. */
        boolean write(String record);
    }

    @Getter
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Verdict {
        private static final Verdict ALLOWED = new Verdict(null, 0L);

        /** Null when a run may start. */
        @Nullable
        private final Refusal refusal;
        /** When to try again, on the phone's clock. 0 when waiting does not help. */
        private final long until;

        public boolean isAllowed() {
            return this.refusal == null;
        }
    }

    private final Store store;
    private final Clock clock;

    public AppleRequestGate(@NonNull final Store store, @NonNull final Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /**
     * Whether a run may start now. Changes nothing.
     *
     * @param login identifies the stored sign-in, so that signing in again ends
     *              {@link Refusal#NEEDS_SIGN_IN} by itself
     */
    public Verdict check(final Trigger trigger, final String login) {
        synchronized (LOCK) {
            final Record record = this.load();
            return record == null
                    ? new Verdict(Refusal.CANNOT_RECORD, 0L) : this.judge(record, trigger, login);
        }
    }

    /** When Apple last declined, on the phone's clock, or 0 when no such wait is running. */
    public long pausedSince() {
        synchronized (LOCK) {
            final Record record = this.load();
            return record == null || record.now >= record.pausedUntil
                    ? 0L : this.wall(record, record.pausedAt);
        }
    }

    /**
     * Start a run, if one may start. Checked and recorded in one step, so two widgets asking at
     * the same moment get one run between them.
     */
    public Run begin(final Trigger trigger, final String login) {
        synchronized (LOCK) {
            final Record record = this.load();
            if (record == null) {
                return new Run(trigger, login, new Verdict(Refusal.CANNOT_RECORD, 0L));
            }
            final Verdict verdict = this.judge(record, trigger, login);
            if (!verdict.isAllowed()) {
                return new Run(trigger, login, verdict);
            }
            record.lastRun = record.now;
            return new Run(trigger, login, this.save(record)
                    ? verdict : new Verdict(Refusal.CANNOT_RECORD, 0L));
        }
    }

    /**
     * The app's own fetch got an answer, so this session works again.
     *
     * <p>It ends {@link Refusal#NEEDS_SIGN_IN} only. A pause runs its course: the app's fetches say
     * nothing about how Apple sees the widget's.
     */
    public void theAppFetchedSuccessfully() {
        synchronized (LOCK) {
            final Record record = this.load();
            if (record != null && record.refusedLogin != null) {
                record.refusedLogin = null;
                this.save(record);
            }
        }
    }

    /** One run. Not kept anywhere: a killed run is over, and the next waits its five minutes. */
    public final class Run {
        private final Trigger trigger;
        private final String login;
        @Getter
        private final Verdict verdict;

        private int used;
        private int reserved;
        private long charge = -1;

        private Run(final Trigger trigger, final String login, final Verdict verdict) {
            this.trigger = trigger;
            this.login = login;
            this.verdict = verdict;
        }

        /**
         * Pay in advance for the next tag.
         *
         * @return how many requests it may cost, or 0 when this run may send nothing more
         */
        public int reserve() {
            synchronized (LOCK) {
                final Record record = this.verdict.isAllowed()
                        ? AppleRequestGate.this.load() : null;
                if (record == null) {
                    return 0;
                }
                final int allowed = Math.min(MAX_PER_TAG, Math.min(
                        MAX_PER_RUN - this.used, perDay(this.trigger) - record.sentToday()));
                if (allowed <= 0) {
                    return 0;
                }
                final Charge paid = new Charge(record.nextCharge++, record.now, allowed);
                record.charges.add(paid);
                if (!AppleRequestGate.this.save(record)) {
                    return 0;
                }
                this.charge = paid.id;
                this.reserved = allowed;
                this.used += allowed;
                return allowed;
            }
        }

        /** Replace the last reservation with what was really sent. */
        public void sent(final int requests) {
            synchronized (LOCK) {
                final Record record = AppleRequestGate.this.load();
                if (record == null || this.charge < 0) {
                    return;
                }
                for (final Iterator<Charge> each = record.charges.iterator(); each.hasNext(); ) {
                    final Charge paid = each.next();
                    if (paid.id == this.charge) {
                        paid.requests = Math.max(0, requests);
                        if (paid.requests == 0) {
                            each.remove();
                        }
                    }
                }
                this.used += Math.max(0, requests) - this.reserved;
                this.charge = -1;
                AppleRequestGate.this.save(record);
            }
        }

        public void end(final Ending ending) {
            synchronized (LOCK) {
                final Record record = AppleRequestGate.this.load();
                if (record == null || ending == Ending.NOTHING_LEARNED) {
                    return;
                }
                if (ending == Ending.SUCCESS) {
                    record.pauses = 0;
                    record.pausedUntil = 0;
                    record.refusedLogin = null;
                } else if (ending == Ending.NEEDS_SIGN_IN) {
                    record.refusedLogin = this.login;
                } else {
                    record.pausedAt = record.now;
                    record.pausedUntil = record.now
                            + PAUSES_MS[Math.min(record.pauses, PAUSES_MS.length - 1)];
                    record.pauses++;
                }
                AppleRequestGate.this.save(record);
            }
        }
    }

    private static int perDay(final Trigger trigger) {
        return trigger == Trigger.MANUAL ? MAX_PER_DAY : MAX_PER_DAY_AUTOMATIC;
    }

    private Verdict judge(final Record record, final Trigger trigger, final String login) {
        if (record.refusedLogin != null && record.refusedLogin.equals(login)) {
            return new Verdict(Refusal.NEEDS_SIGN_IN, 0L);
        }
        if (record.now < record.pausedUntil) {
            return new Verdict(Refusal.PAUSED, this.wall(record, record.pausedUntil));
        }
        if (record.lastRun >= 0 && record.now < record.lastRun + BETWEEN_RUNS_MS) {
            return new Verdict(Refusal.TOO_SOON,
                    this.wall(record, record.lastRun + BETWEEN_RUNS_MS));
        }
        final long roomAt = record.timeWithRoomUnder(perDay(trigger));
        if (record.now < roomAt) {
            return new Verdict(Refusal.DAILY_LIMIT, this.wall(record, roomAt));
        }
        return Verdict.ALLOWED;
    }

    private long wall(final Record record, final long at) {
        return this.clock.wallMillis() + (at - record.now);
    }

    /** The record as of now, or null when nothing may be sent because it cannot be kept. */
    @Nullable
    private Record load() {
        final String stored = this.store.read();
        final Record record;
        try {
            record = stored == null
                    ? Record.fresh(this.clock.wallMillis()) : new Record(new JSONObject(stored));
        } catch (final JSONException unreadable) {
            // What was spent is unknown, so all of it was. A day later this is an ordinary record.
            Log.w(TAG, "The record of requests is unreadable; allowing none for a day", unreadable);
            final Record full = Record.fresh(this.clock.wallMillis());
            full.anchor(this.clock);
            full.lastRun = full.now;
            full.charges.add(new Charge(full.nextCharge++, full.now, MAX_PER_DAY));
            return this.save(full) ? full : null;
        }

        final boolean rebooted = stored != null && !record.isFromThisBoot(this.clock);
        record.now = stored == null ? record.at : record.timeNow(this.clock);
        record.anchor(this.clock);
        record.forgetOldCharges();
        // Written at once: until it is, each reading would start again from the old boot, and a
        // clock that went back over the restart would hold time still.
        return !rebooted || this.save(record) ? record : null;
    }

    private boolean save(final Record record) {
        try {
            return this.store.write(record.toJson());
        } catch (final JSONException e) {
            Log.e(TAG, "Could not write down what was sent to Apple", e);
            return false;
        }
    }

    @AllArgsConstructor
    private static final class Charge {
        private final long id;
        private final long at;
        private int requests;
    }

    private static final class Record {
        /** The gate's own time, and the clocks as they were at that moment. */
        private long at;
        private long wall;
        private long sinceBoot;
        private int boot;

        private long now;

        private long lastRun = -1;
        private int pauses;
        private long pausedAt;
        private long pausedUntil;
        @Nullable
        private String refusedLogin;
        private long nextCharge;
        private final List<Charge> charges = new ArrayList<>();

        private static Record fresh(final long wallNow) {
            final Record record = new Record();
            record.at = wallNow;
            record.now = wallNow;
            return record;
        }

        private Record() {
        }

        private Record(final JSONObject json) throws JSONException {
            this.at = json.getLong("at");
            this.wall = json.getLong("wall");
            this.sinceBoot = json.getLong("sinceBoot");
            this.boot = json.getInt("boot");
            this.lastRun = json.getLong("lastRun");
            this.pauses = json.getInt("pauses");
            this.pausedAt = json.getLong("pausedAt");
            this.pausedUntil = json.getLong("pausedUntil");
            this.refusedLogin = json.has("refusedLogin") ? json.getString("refusedLogin") : null;
            this.nextCharge = json.getLong("nextCharge");
            final JSONArray sent = json.getJSONArray("charges");
            for (int i = 0; i < sent.length(); i++) {
                final JSONArray each = sent.getJSONArray(i);
                this.charges.add(new Charge(each.getLong(0), each.getLong(1), each.getInt(2)));
            }
        }

        private String toJson() throws JSONException {
            final JSONArray sent = new JSONArray();
            for (final Charge each : this.charges) {
                sent.put(new JSONArray().put(each.id).put(each.at).put(each.requests));
            }
            final JSONObject json = new JSONObject()
                    .put("at", this.at).put("wall", this.wall)
                    .put("sinceBoot", this.sinceBoot).put("boot", this.boot)
                    .put("lastRun", this.lastRun)
                    .put("pauses", this.pauses).put("pausedAt", this.pausedAt)
                    .put("pausedUntil", this.pausedUntil)
                    .put("nextCharge", this.nextCharge).put("charges", sent);
            if (this.refusedLogin != null) {
                json.put("refusedLogin", this.refusedLogin);
            }
            return json.toString();
        }

        private boolean isFromThisBoot(final Clock clock) {
            // The second half covers a phone that cannot say how often it booted.
            return clock.bootCount() == this.boot && clock.sinceBootMillis() >= this.sinceBoot;
        }

        private long timeNow(final Clock clock) {
            return this.at + (this.isFromThisBoot(clock)
                    ? clock.sinceBootMillis() - this.sinceBoot
                    : Math.max(0L, clock.wallMillis() - this.wall));
        }

        private void anchor(final Clock clock) {
            this.at = this.now;
            this.wall = clock.wallMillis();
            this.sinceBoot = clock.sinceBootMillis();
            this.boot = clock.bootCount();
        }

        private void forgetOldCharges() {
            this.charges.removeIf(each -> this.now >= each.at + DAY_MS);
        }

        private int sentToday() {
            int total = 0;
            for (final Charge each : this.charges) {
                total += each.requests;
            }
            return total;
        }

        /** The moment enough requests have aged out to leave room for one more. */
        private long timeWithRoomUnder(final int limit) {
            int total = this.sentToday();
            if (total < limit) {
                return this.now;
            }
            final List<Charge> oldestFirst = new ArrayList<>(this.charges);
            oldestFirst.sort(Comparator.comparingLong(each -> each.at));
            for (final Charge each : oldestFirst) {
                total -= each.requests;
                if (total < limit) {
                    return each.at + DAY_MS;
                }
            }
            return this.now + DAY_MS;
        }
    }
}
