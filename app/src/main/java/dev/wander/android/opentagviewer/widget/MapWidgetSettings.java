package dev.wander.android.opentagviewer.widget;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.Value;

/** What one widget shows and how. Kept as JSON, one text per widget: see {@link MapWidgetStore}. */
@Value
@Builder(toBuilder = true)
public class MapWidgetSettings {
    private static final String TAG = MapWidgetSettings.class.getSimpleName();

    private static final long HOUR = 3_600_000L;

    /** How far back the path goes. */
    public enum Period {
        /** The pins only. */
        NEWEST,
        TODAY,
        DAY,
        THREE_DAYS,
        WEEK;

        /**
         * Where the path starts. With {@link #NEWEST} that is now, so there is none.
         *
         * <p>Midnight comes from a calendar, because the day the clocks change is 23 or 25 hours
         * long.
         */
        long start(final long now, final TimeZone zone) {
            switch (this) {
                case TODAY:
                    final Calendar midnight = new GregorianCalendar(zone);
                    midnight.setTimeInMillis(now);
                    midnight.set(Calendar.HOUR_OF_DAY, 0);
                    midnight.set(Calendar.MINUTE, 0);
                    midnight.set(Calendar.SECOND, 0);
                    midnight.set(Calendar.MILLISECOND, 0);
                    return midnight.getTimeInMillis();
                case DAY:
                    return now - 24 * HOUR;
                case THREE_DAYS:
                    return now - 3 * 24 * HOUR;
                case WEEK:
                    return now - 7 * 24 * HOUR;
                case NEWEST:
                default:
                    return now;
            }
        }
    }

    public enum MapStyle { SYSTEM, STANDARD, DARK, GREY, MUTED, NONE }

    public enum View { EVERYTHING, NEWEST_POSITION }

    @Getter
    @AllArgsConstructor
    public enum Thickness {
        THIN(2f), NORMAL(3.5f), THICK(5.5f);

        private final float dp;
    }

    /** The hours offered for the automatic refresh. 0 is off. */
    static final List<Integer> REFRESH_HOURS = List.of(0, 1, 3, 6, 12);

    /** Null means every tag, those added later included. */
    @Nullable
    Set<String> onlyTags;
    @NonNull
    @Builder.Default
    Period period = Period.TODAY;
    @NonNull
    @Builder.Default
    MapStyle mapStyle = MapStyle.SYSTEM;
    @NonNull
    @Builder.Default
    View view = View.EVERYTHING;
    @NonNull
    @Builder.Default
    Thickness thickness = Thickness.NORMAL;
    boolean namesOnMap;
    /** Whether the tags are listed under the status line, where the size has room for them. */
    @Builder.Default
    boolean tagList = true;
    int refreshHours;

    public static MapWidgetSettings defaults() {
        return builder().build();
    }

    public boolean shows(final String beaconId) {
        return this.onlyTags == null || this.onlyTags.contains(beaconId);
    }

    public boolean refreshesItself() {
        return this.refreshHours > 0;
    }

    String toJson() {
        try {
            return new JSONObject()
                    .put("tags", this.onlyTags == null ? null : new JSONArray(this.onlyTags))
                    .put("period", this.period.name())
                    .put("mapStyle", this.mapStyle.name())
                    .put("view", this.view.name())
                    .put("thickness", this.thickness.name())
                    .put("namesOnMap", this.namesOnMap)
                    .put("tagList", this.tagList)
                    .put("refreshHours", this.refreshHours)
                    .toString();
        } catch (final JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Anything missing or unknown falls back to its default, so an older or newer text still works. */
    static MapWidgetSettings fromJson(@Nullable final String text) {
        final MapWidgetSettings defaults = defaults();
        if (text == null) {
            return defaults;
        }
        try {
            final JSONObject json = new JSONObject(text);
            final int hours = json.optInt("refreshHours", 0);
            return builder()
                    .onlyTags(tagsFrom(json.optJSONArray("tags")))
                    .period(named(Period.values(), json, "period", defaults.period))
                    .mapStyle(named(MapStyle.values(), json, "mapStyle", defaults.mapStyle))
                    .view(named(View.values(), json, "view", defaults.view))
                    .thickness(named(Thickness.values(), json, "thickness", defaults.thickness))
                    .namesOnMap(json.optBoolean("namesOnMap", false))
                    .tagList(json.optBoolean("tagList", defaults.tagList))
                    .refreshHours(REFRESH_HOURS.contains(hours) ? hours : 0)
                    .build();
        } catch (final JSONException e) {
            Log.w(TAG, "A widget's settings are unreadable; using the defaults", e);
            return defaults;
        }
    }

    @Nullable
    private static Set<String> tagsFrom(@Nullable final JSONArray stored) {
        if (stored == null) {
            return null;
        }
        final Set<String> tags = new LinkedHashSet<>();
        for (int i = 0; i < stored.length(); i++) {
            tags.add(stored.optString(i));
        }
        return tags;
    }

    private static <T extends Enum<T>> T named(
            final T[] all, final JSONObject json, final String key, final T otherwise) {
        final String name = json.optString(key);
        for (final T each : all) {
            if (each.name().equals(name)) {
                return each;
            }
        }
        return otherwise;
    }
}
