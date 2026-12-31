package dev.wander.android.opentagviewer.widget;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import android.content.Context;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dev.wander.android.opentagviewer.db.room.OpenTagViewerDatabase;
import dev.wander.android.opentagviewer.db.room.entity.BeaconNamingRecord;
import dev.wander.android.opentagviewer.db.room.entity.Import;
import dev.wander.android.opentagviewer.db.room.entity.LocationReport;
import dev.wander.android.opentagviewer.db.room.entity.OwnedBeacon;
import dev.wander.android.opentagviewer.util.TimesToday;

/**
 * Invented tags near the Eiffel Tower, in the app's own database, with keys that FindMy.py accepts
 * and an alignment from half an hour ago.
 *
 * <p>Real enough to be fetched for, which is what the request counts need. The keys are bytes
 * repeated and belong to nothing.
 */
final class SeededTags {
    static final double LATITUDE = 48.858370;
    static final double LONGITUDE = 2.294481;

    private static final String A_TEST_USER = "widget-fixture@example.com";
    private static final long PAIRED = Instant.parse("2025-02-27T20:00:00Z").toEpochMilli();
    private static final long KEY_LIVES_MS = 15 * 60_000L;

    private static final String A_PLIST = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<plist version=\"1.0\"><dict>"
            + "<key>batteryLevel</key><integer>1</integer>"
            + "<key>model</key><string></string>"
            + "<key>pairingDate</key><date>2025-02-27T20:00:00Z</date>"
            + "<key>privateKey</key><dict><key>key</key><dict>"
            + "<key>data</key><data>bm90LWEtcmVhbC1rZXk=</data></dict></dict>"
            + "<key>productId</key><integer>21760</integer>"
            + "<key>stableIdentifier</key><array><string>2001~#0~#A0</string></array>"
            + "<key>systemVersion</key><string>2.0.73</string>"
            + "<key>vendorId</key><integer>76</integer>"
            + "</dict></plist>";

    private final Context context = getInstrumentation().getTargetContext();
    private final OpenTagViewerDatabase db = OpenTagViewerDatabase.getInstance(this.context);
    private final List<String> ids = new ArrayList<>();

    List<String> ids() {
        return List.copyOf(this.ids);
    }

    SeededTags add(final String... names) {
        final long importId = this.db.importDao().insert(Import.builder()
                .version("0.0.2").importedAt(1_700_000_000_000L).exportedAt(1_699_000_000_000L)
                .sourceUser(A_TEST_USER).exportedVia("OpenTagViewer.wizard:test").build());
        for (final String name : names) {
            final int number = this.ids.size();
            final String id = "widget-tag-" + number;
            this.ids.add(id);
            this.db.ownedBeaconDao().insertAll(OwnedBeacon.builder()
                    .id(id).importId(importId).content(A_PLIST).version("0.0.2")
                    .fromAccount(false).isRemoved(false)
                    .accessoryJson(accessory(number, System.currentTimeMillis() - 30 * 60_000L))
                    .build());
            this.db.beaconNamingRecordDao().insertAll(BeaconNamingRecord.builder()
                    .id(id).importId(importId).version("0.0.2").isRemoved(false)
                    .content("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                            + "<plist version=\"1.0\"><dict>"
                            + "<key>identifier</key><string>" + id + "</string>"
                            + "<key>name</key><string>" + name + "</string>"
                            + "</dict></plist>")
                    .build());
            for (int i = 0; i < 4; i++) {
                this.report(id, TimesToday.at(i), LATITUDE + number * 0.004 + i * 0.001,
                        LONGITUDE + i * 0.002);
            }
        }
        return this;
    }

    void report(final String id, final long at, final double latitude, final double longitude) {
        this.db.locationReportDao().insertAll(LocationReport.builder()
                .hashId(id + "-" + at).beaconId(id).publishedAt(at).description("Wi-Fi")
                .timestamp(at).confidence(2).latitude(latitude).longitude(longitude)
                .horizontalAccuracy(83).status(144).lastUpdate(at)
                .provenance(LocationReport.PROVENANCE_APPLE).build());
    }

    /** As FindMy.py writes one. Aligned at {@code at}, so that one request finds it. */
    static String accessory(final int number, final long at) {
        return String.format(Locale.ROOT, "{\"type\": \"accessory\", \"master_key\": \"%s\","
                        + " \"skn\": \"%s\", \"sks\": \"%s\", \"paired_at\": \"%s\","
                        + " \"name\": null, \"model\": null, \"identifier\": null,"
                        + " \"group_identifier\": null, \"serial_number\": null,"
                        + " \"alignment_date\": \"%s\", \"alignment_index\": %d}",
                bytes(number * 3 + 1, 28), bytes(number * 3 + 2, 32), bytes(number * 3 + 3, 32),
                iso(PAIRED), iso(at), (at - PAIRED) / KEY_LIVES_MS);
    }

    private static String iso(final long at) {
        return Instant.ofEpochSecond(at / 1000).toString().replace("Z", "+00:00");
    }

    private static String bytes(final int value, final int count) {
        final StringBuilder hex = new StringBuilder();
        for (int i = 0; i < count; i++) {
            hex.append(String.format(Locale.ROOT, "%02x", value));
        }
        return hex.toString();
    }

    void remove() {
        for (final String id : this.ids) {
            this.db.ownedBeaconDao().deleteById(id);
            this.db.beaconNamingRecordDao().deleteById(id);
        }
        for (final Import stale : this.db.importDao().getImportsFromUser(A_TEST_USER)) {
            this.db.importDao().delete(stale);
        }
    }
}
