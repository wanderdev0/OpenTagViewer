package dev.wander.android.opentagviewer.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import dev.wander.android.opentagviewer.MapsActivity;
import dev.wander.android.opentagviewer.R;
import lombok.Builder;

/** Turns what was drawn and decided into what the home screen is given. */
@Builder
final class MapWidgetViews {
    private static final int IMMUTABLE =
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;

    private static final float STATUS_TEXT_DP = 12.5f;
    private static final float NAME_TEXT_DP = 13f;
    private static final float TIME_TEXT_DP = 11.5f;
    /** The rows have fixed heights, so larger system text is followed only this far. */
    private static final float LARGEST_TEXT = 1.25f;

    @NonNull
    private final Context context;
    private final int widgetId;
    @NonNull
    private final WidgetTexts texts;
    @NonNull
    private final WidgetPlan plan;
    /** One look, or a light and a dark one between which the home screen chooses. */
    @NonNull
    private final List<MapLook> looks;
    /** One for each look, or null to show no picture at all. */
    @Nullable
    private final List<Bitmap> pictures;
    @NonNull
    private final List<TagOnMap> tags;
    @NonNull
    private final String status;
    private final long now;

    RemoteViews build() {
        final RemoteViews views = this.empty();
        this.addPictures(views);
        this.addStatus(views, this.status);
        this.addLegend(views);
        this.addButtons(views);
        return views;
    }

    private boolean followsSystem() {
        return this.looks.size() > 1;
    }

    private RemoteViews empty() {
        return new RemoteViews(this.context.getPackageName(), this.followsSystem()
                ? R.layout.widget_map_system : R.layout.widget_map_fixed);
    }

    private void addPictures(final RemoteViews views) {
        if (!this.followsSystem()) {
            this.useFixedColours(views);
        }
        if (this.pictures == null) {
            // Said and not left out: the launcher keeps the picture it has until told otherwise.
            views.setImageViewResource(
                    R.id.map_widget_picture_day, android.R.color.transparent);
            views.setImageViewResource(
                    R.id.map_widget_picture_night, android.R.color.transparent);
        } else {
            views.setImageViewBitmap(R.id.map_widget_picture_day, this.pictures.get(0));
            if (this.followsSystem()) {
                views.setImageViewBitmap(R.id.map_widget_picture_night, this.pictures.get(1));
            }
        }
        views.setOnClickPendingIntent(R.id.map_widget_map, this.openMap(null));
    }

    private void useFixedColours(final RemoteViews views) {
        final boolean dark = this.looks.get(0).isDark();
        views.setViewVisibility(R.id.map_widget_picture_day, View.VISIBLE);
        views.setViewVisibility(R.id.map_widget_picture_night, View.GONE);
        views.setInt(R.id.map_widget_panel, "setBackgroundColor", this.context.getColor(dark
                ? R.color.map_widget_panel_dark : R.color.map_widget_panel_light));
        views.setTextColor(R.id.map_widget_status, textColour(this.context, dark));
        for (final int button : new int[]{R.id.map_widget_refresh, R.id.map_widget_settings}) {
            views.setInt(button, "setBackgroundResource", dark
                    ? R.drawable.map_widget_button_dark : R.drawable.map_widget_button_light);
            views.setInt(button, "setColorFilter", textColour(this.context, dark));
        }
    }

    private static int textColour(final Context context, final boolean dark) {
        return context.getColor(dark ? R.color.map_widget_text_dark : R.color.map_widget_text_light);
    }

    private void addStatus(final RemoteViews views, final String text) {
        views.setTextViewText(R.id.map_widget_status, text);
        this.setTextSize(views, R.id.map_widget_status, STATUS_TEXT_DP);
        views.setContentDescription(R.id.map_widget_map,
                this.texts.of(R.string.map_widget_map_described, text));
    }

    private void setTextSize(final RemoteViews views, final int id, final float dp) {
        final float scale = Math.min(
                LARGEST_TEXT, this.context.getResources().getConfiguration().fontScale);
        views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, dp * scale);
    }

    private void addLegend(final RemoteViews views) {
        // The launcher reuses the widget it already has, rows included.
        views.removeAllViews(R.id.map_widget_legend);
        views.setViewVisibility(R.id.map_widget_legend,
                this.plan.getRows() == 0 ? View.GONE : View.VISIBLE);
        for (int row = 0; row < this.plan.getRows(); row++) {
            final RemoteViews line = new RemoteViews(
                    this.context.getPackageName(), R.layout.widget_map_legend_row);
            for (int column = 0; column < this.plan.getColumns(); column++) {
                line.addView(R.id.map_widget_legend_row,
                        this.entry(row * this.plan.getColumns() + column));
            }
            views.addView(R.id.map_widget_legend, line);
        }
    }

    private RemoteViews entry(final int place) {
        final RemoteViews entry = new RemoteViews(
                this.context.getPackageName(), R.layout.widget_map_legend_entry);
        if (!this.followsSystem()) {
            final int colour = textColour(this.context, this.looks.get(0).isDark());
            entry.setTextColor(R.id.map_widget_entry_name, colour);
            entry.setTextColor(R.id.map_widget_entry_time, colour);
            entry.setViewVisibility(R.id.map_widget_entry_dot_day, View.VISIBLE);
            entry.setViewVisibility(R.id.map_widget_entry_dot_night, View.GONE);
        }
        this.setTextSize(entry, R.id.map_widget_entry_name, NAME_TEXT_DP);
        this.setTextSize(entry, R.id.map_widget_entry_time, TIME_TEXT_DP);

        if (place < this.plan.getNamed()) {
            this.describe(entry, this.tags.get(place));
        } else if (place == this.plan.getNamed() && this.plan.getMore() > 0) {
            entry.setViewVisibility(R.id.map_widget_entry_dots, View.INVISIBLE);
            entry.setTextViewText(R.id.map_widget_entry_name,
                    this.texts.of(R.string.map_widget_more_tags, this.plan.getMore()));
            entry.setViewVisibility(R.id.map_widget_entry_time, View.GONE);
            entry.setOnClickPendingIntent(R.id.map_widget_entry, this.openMap(null));
        } else {
            entry.setViewVisibility(R.id.map_widget_entry, View.INVISIBLE);
        }
        return entry;
    }

    private void describe(final RemoteViews entry, final TagOnMap tag) {
        entry.setTextViewText(R.id.map_widget_entry_name, tag.getName());
        entry.setTextViewText(R.id.map_widget_entry_time, tag.getNewest() == null
                ? this.texts.of(R.string.map_widget_no_positions)
                : this.texts.time(tag.getNewest().getTime(), this.now));
        entry.setInt(R.id.map_widget_entry_dot_day, "setColorFilter",
                this.looks.get(0).tagColour(tag.getColour()));
        if (this.followsSystem()) {
            entry.setInt(R.id.map_widget_entry_dot_night, "setColorFilter",
                    this.looks.get(1).tagColour(tag.getColour()));
        }
        entry.setOnClickPendingIntent(R.id.map_widget_entry, this.openMap(tag.getBeaconId()));
    }

    private void addButtons(final RemoteViews views) {
        views.setOnClickPendingIntent(R.id.map_widget_refresh, PendingIntent.getBroadcast(
                this.context, 0, MapWidgetProvider.refreshIntent(this.context, this.widgetId),
                IMMUTABLE));
        views.setOnClickPendingIntent(R.id.map_widget_settings, PendingIntent.getActivity(
                this.context, 0, new Intent(this.context, MapWidgetSettingsActivity.class)
                        .setData(address("settings", String.valueOf(this.widgetId)))
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, this.widgetId)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                IMMUTABLE));
    }

    /**
     * The map, on one tag or as it is.
     *
     * <p>Never the history screen. In a process where the map has not restored the account yet, it
     * marks days as fetched without having asked Apple, and those days then stay empty.
     */
    private PendingIntent openMap(@Nullable final String beaconId) {
        final Intent open = new Intent(this.context, MapsActivity.class)
                .setData(address("map", beaconId == null ? "" : beaconId))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (beaconId != null) {
            open.putExtra(MapsActivity.EXTRA_BEACON_ID, beaconId);
        }
        return PendingIntent.getActivity(this.context, 0, open, IMMUTABLE);
    }

    /**
     * Never opened by anybody. Two pending intents that differ only in their extras are the same
     * one to Android, so each gets an address of its own.
     */
    static Uri address(final String kind, final String id) {
        return new Uri.Builder().scheme("opentagviewer-widget").authority(kind)
                .appendPath(id).build();
    }
}
