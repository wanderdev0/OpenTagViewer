package dev.wander.android.opentagviewer.widget;

import android.content.Context;
import android.content.res.Configuration;
import android.os.LocaleList;
import android.text.format.DateFormat;
import android.text.format.DateUtils;

import androidx.annotation.NonNull;

import java.util.Date;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.repo.UserSettingsRepository;

/** The widget's words and times, in the language chosen in the app. */
final class WidgetTexts {
    private final Context context;

    WidgetTexts(@NonNull final Context context) {
        final String language = Patient.call(new UserSettingsRepository(
                UserSettingsDataStore.getInstance(context.getApplicationContext()))::getUserSettings,
                Patient.READING_MS).getLanguage();
        if (language == null || language.isEmpty()) {
            this.context = context;
            return;
        }
        // Below Android 13 the app's language reaches its activities only, and a widget has none.
        final Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.setLocales(LocaleList.forLanguageTags(language));
        this.context = context.createConfigurationContext(configuration);
    }

    String of(final int id) {
        return this.context.getString(id);
    }

    String of(final int id, final Object argument) {
        return this.context.getString(id, argument);
    }

    String status(final StatusLine line, final long now) {
        final String time = line.getTime() == 0 ? "" : this.time(line.getTime(), now);
        switch (line.getState()) {
            case UPDATED:
                return this.of(R.string.map_widget_updated, time);
            case UPDATING:
                return this.of(R.string.map_widget_updating);
            case NO_ANISETTE:
                return this.of(R.string.map_widget_no_anisette);
            case NO_INTERNET:
                return this.of(R.string.map_widget_no_internet);
            case WAIT:
                return this.of(R.string.map_widget_wait_until, time);
            case PAUSED:
                return this.of(R.string.map_widget_paused_until, time);
            case SIGN_IN:
                return this.of(R.string.map_widget_sign_in);
            case SESSION_ENDED:
                return this.of(R.string.map_widget_session_ended);
            case OPEN_THE_APP:
                return this.of(R.string.map_widget_open_the_app);
            case NO_TAGS:
                return this.of(R.string.map_widget_no_tags);
            case NO_POSITIONS:
                return this.of(R.string.map_widget_no_positions);
            case MAP_NOT_LOADED:
                return line.getTime() == 0 ? this.of(R.string.map_widget_load_the_map)
                        : this.of(R.string.map_widget_updated_load_the_map, time);
            case NEVER_UPDATED:
            default:
                return this.of(R.string.map_widget_never_updated);
        }
    }

    /**
     * The time on the clock, with the day when it is not today.
     *
     * <p>Never "5 minutes ago". The home screen keeps showing a text for as long as nothing
     * replaces it, and that one would be wrong a minute later.
     */
    String time(final long at, final long now) {
        final String clock = DateFormat.getTimeFormat(this.context).format(new Date(at));
        if (DateUtils.isToday(at) || Math.abs(now - at) < DateUtils.MINUTE_IN_MILLIS) {
            return clock;
        }
        return DateUtils.formatDateTime(this.context, at,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH
                        | DateUtils.FORMAT_NO_YEAR) + " " + clock;
    }
}
