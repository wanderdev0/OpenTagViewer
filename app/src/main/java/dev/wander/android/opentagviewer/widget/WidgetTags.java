package dev.wander.android.opentagviewer.widget;

import android.content.Context;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import dev.wander.android.opentagviewer.data.model.BeaconInformation;
import dev.wander.android.opentagviewer.data.model.BeaconLocationReport;
import dev.wander.android.opentagviewer.db.datastore.UserSettingsDataStore;
import dev.wander.android.opentagviewer.db.repo.BeaconRepository;
import dev.wander.android.opentagviewer.db.repo.UserSettingsRepository;
import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.source.ExternalAccessory;
import dev.wander.android.opentagviewer.util.TagOrder;
import dev.wander.android.opentagviewer.util.TagVisibility;
import dev.wander.android.opentagviewer.util.parse.BeaconDataParser;

/**
 * What a widget draws, read from the database and nowhere else. Every method blocks.
 */
final class WidgetTags {
    private final Context context;
    private final BeaconRepository beacons;

    WidgetTags(@NonNull final Context context) {
        this.context = context.getApplicationContext();
        this.beacons = new BeaconRepository(OpenTagViewerDatabase.getInstance(this.context));
    }

    /** Every tag the app shows, in the app's order. */
    List<BeaconInformation> all() {
        final boolean showAppleDevices = Patient.call(new UserSettingsRepository(
                UserSettingsDataStore.getInstance(this.context))::getUserSettings,
                Patient.READING_MS).shouldShowAppleDevices();
        return TagOrder.sorted(TagVisibility.visible(
                BeaconDataParser.parse(Patient.first(this.beacons.getAllBeacons())),
                showAppleDevices));
    }

    List<BeaconInformation> shownBy(final MapWidgetSettings settings) {
        return this.all().stream()
                .filter(tag -> settings.shows(tag.getBeaconId()))
                .collect(Collectors.toList());
    }

    /** The tags a widget shows, with their newest position and their path since {@code start}. */
    List<TagOnMap> onMap(final MapWidgetSettings settings, final long start, final long now) {
        final Map<String, BeaconLocationReport> newest =
                Patient.first(this.beacons.getLastLocationsForAll());

        final MapWidgetStore store = new MapWidgetStore(this.context);
        final List<TagOnMap> tags = new ArrayList<>();
        for (final BeaconInformation tag : this.shownBy(settings)) {
            final String id = tag.getBeaconId();
            final BeaconLocationReport last = newest.get(id);
            final List<Position> path = last == null || start >= now ? List.of()
                    : Patient.first(this.beacons.getLocationsFor(id, start, now + 1)).stream()
                            .map(WidgetTags::position)
                            .collect(Collectors.toList());
            tags.add(new TagOnMap(id, tag.getName() == null ? "" : tag.getName(), tags.size(),
                    new TagBadge(this.context, tag), last == null ? null : position(last), path,
                    !tag.isIgnored() && !ExternalAccessory.isGoogle(tag.getOwnedBeaconAccessoryJson()),
                    store.answeredAt(id)));
        }
        return tags;
    }

    private static Position position(final BeaconLocationReport report) {
        return new Position(report.getTimestamp(), report.getLatitude(), report.getLongitude());
    }
}
