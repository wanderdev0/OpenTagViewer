package dev.wander.android.opentagviewer.widget;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

import androidx.annotation.Nullable;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** {@link AppleRequestGate} on this phone. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PhoneGate {
    static final String FILE = "map_widget_requests";
    private static final String RECORD = "record";
    private static final int UNKNOWN = -1;

    static AppleRequestGate of(final Context context) {
        final Context app = context.getApplicationContext();
        final SharedPreferences prefs = app.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        return new AppleRequestGate(new AppleRequestGate.Store() {
            @Nullable
            @Override
            public String read() {
                return prefs.getString(RECORD, null);
            }

            @Override
            public boolean write(final String record) {
                // commit() and never apply(): the request goes out next, and apply() would lose
                // the record of it with the process.
                return prefs.edit().putString(RECORD, record).commit();
            }
        }, new AppleRequestGate.Clock() {
            @Override
            public long wallMillis() {
                return System.currentTimeMillis();
            }

            @Override
            public long sinceBootMillis() {
                return SystemClock.elapsedRealtime();
            }

            @Override
            public int bootCount() {
                return Settings.Global.getInt(
                        app.getContentResolver(), Settings.Global.BOOT_COUNT, UNKNOWN);
            }
        });
    }
}
