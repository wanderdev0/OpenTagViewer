package dev.wander.android.opentagviewer.widget;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import dev.wander.android.opentagviewer.widget.RefreshRun.Outcome;
import dev.wander.android.opentagviewer.widget.RefreshRun.Result;
import lombok.Value;

/**
 * What is remembered about the widgets on the home screen: their settings, what they show now, and
 * how the last refresh went.
 *
 * <p>Its own preferences file rather than fields on {@code UserSettings}, because it is per widget
 * and goes away with it. What was sent to Apple is not in here but with {@link AppleRequestGate},
 * and outlives both the widgets and "erase all data".
 */
public final class MapWidgetStore {
    private static final String TAG = MapWidgetStore.class.getSimpleName();

    static final String FILE = "map_widgets";

    private static final String SETTINGS = "settings.";
    private static final String SIZES = "sizes.";
    private static final String TAGS_DRAWN = "tagsDrawn.";
    private static final String ANSWER = "answer.";
    private static final String ANSWERED_AT = "answeredAt.";
    private static final String ANSWER_UNTIL = "answerUntil.";
    private static final String WANTS_TILES = "wantsTiles.";
    private static final String ASKED_AT = "askedAt.";
    private static final String ANSWERED_ABOUT_AT = "answeredAboutAt.";

    /** What the last tap on a widget's refresh button came to. */
    @Value
    static class Answer {
        Outcome outcome;
        long at;
        long until;
    }

    private final SharedPreferences prefs;

    public MapWidgetStore(@NonNull final Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public MapWidgetSettings settings(final int widgetId) {
        return MapWidgetSettings.fromJson(this.prefs.getString(SETTINGS + widgetId, null));
    }

    /** False for a widget that is only just being placed. */
    boolean hasSettings(final int widgetId) {
        return this.prefs.contains(SETTINGS + widgetId);
    }

    public void saveSettings(final int widgetId, final MapWidgetSettings settings) {
        this.prefs.edit().putString(SETTINGS + widgetId, settings.toJson()).apply();
    }

    /** The sizes a widget was last drawn at, to tell a resize from a launcher repeating itself. */
    @Nullable
    String sizes(final int widgetId) {
        return this.prefs.getString(SIZES + widgetId, null);
    }

    Set<String> tagsDrawn(final int widgetId) {
        return new HashSet<>(this.prefs.getStringSet(TAGS_DRAWN + widgetId, Set.of()));
    }

    void drawn(final int widgetId, final String sizes, final Collection<String> tags) {
        this.prefs.edit().putString(SIZES + widgetId, sizes)
                .putStringSet(TAGS_DRAWN + widgetId, new HashSet<>(tags)).apply();
    }

    @Nullable
    Answer answer(final int widgetId) {
        final String name = this.prefs.getString(ANSWER + widgetId, null);
        try {
            return name == null ? null : new Answer(Outcome.valueOf(name),
                    this.prefs.getLong(ANSWERED_AT + widgetId, 0L),
                    this.prefs.getLong(ANSWER_UNTIL + widgetId, 0L));
        } catch (final IllegalArgumentException fromAnotherVersion) {
            Log.w(TAG, "Ignoring an outcome this version does not know", fromAnotherVersion);
            return null;
        }
    }

    void answered(final int widgetId, final Result result, final long at) {
        this.prefs.edit().putString(ANSWER + widgetId, result.getOutcome().name())
                .putLong(ANSWERED_AT + widgetId, at)
                .putLong(ANSWER_UNTIL + widgetId, result.getUntil()).apply();
    }

    /** A person did something that allows this widget's map to be downloaded once. */
    void wantTiles(final int widgetId, final boolean wanted) {
        final SharedPreferences.Editor edit = this.prefs.edit();
        if (wanted) {
            edit.putBoolean(WANTS_TILES + widgetId, true).apply();
        } else {
            edit.remove(WANTS_TILES + widgetId).apply();
        }
    }

    boolean wantsTiles(final int widgetId) {
        return this.prefs.getBoolean(WANTS_TILES + widgetId, false);
    }

    /**
     * When Apple last said how things stand with a tag, or null if that was never seen.
     *
     * <p>Kept here although the database has the time of each tag's last scan: that one also counts
     * a fetch Apple only sent empty bodies to. And kept for people without a widget, so that the
     * first one placed does not say it was never updated.
     */
    @Nullable
    Long answeredAt(final String beaconId) {
        return this.prefs.contains(ANSWERED_ABOUT_AT + beaconId)
                ? (Long) this.prefs.getLong(ANSWERED_ABOUT_AT + beaconId, 0L) : null;
    }

    void answeredAbout(final Collection<String> beaconIds, final long at) {
        final SharedPreferences.Editor edit = this.prefs.edit();
        for (final String beaconId : beaconIds) {
            edit.putLong(ANSWERED_ABOUT_AT + beaconId, at);
        }
        edit.apply();
    }

    /**
     * When a widget last asked about a tag, answered or not, or null.
     *
     * <p>Beside the database's own record of scans, which only knows answers. Without this a tag
     * that never answers would be first in line every time.
     */
    @Nullable
    Long askedAt(final String beaconId) {
        return this.prefs.contains(ASKED_AT + beaconId)
                ? (Long) this.prefs.getLong(ASKED_AT + beaconId, 0L) : null;
    }

    void asked(final String beaconId, final long at) {
        this.prefs.edit().putLong(ASKED_AT + beaconId, at).apply();
    }

    void forget(final int widgetId) {
        final SharedPreferences.Editor edit = this.prefs.edit();
        for (final String key : new String[]{SETTINGS, SIZES, TAGS_DRAWN, ANSWER, ANSWERED_AT,
                ANSWER_UNTIL, WANTS_TILES}) {
            edit.remove(key + widgetId);
        }
        edit.apply();
    }

    /**
     * Everything that names a tag or says when one was seen, for "erase all data".
     *
     * <p>The rest of a widget's settings stay, because the widget does. One that showed chosen tags
     * shows none afterwards, rather than all of whatever is imported next.
     */
    void forgetTags() {
        final SharedPreferences.Editor edit = this.prefs.edit();
        for (final String key : this.prefs.getAll().keySet()) {
            if (key.startsWith(SETTINGS)) {
                final MapWidgetSettings settings =
                        MapWidgetSettings.fromJson(this.prefs.getString(key, null));
                if (settings.getOnlyTags() != null) {
                    edit.putString(key, settings.toBuilder().onlyTags(Set.of()).build().toJson());
                }
            } else if (!key.startsWith(SIZES) && !key.startsWith(WANTS_TILES)) {
                edit.remove(key);
            }
        }
        // Not apply(): this is part of an erase, and has to be done when it says so.
        if (!edit.commit()) {
            Log.w(TAG, "Could not forget the widgets' tags");
        }
    }
}
