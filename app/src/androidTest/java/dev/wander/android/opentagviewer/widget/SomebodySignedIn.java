package dev.wander.android.opentagviewer.widget;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import android.content.Context;

import java.nio.charset.StandardCharsets;

import dev.wander.android.opentagviewer.DeviceStateGuard;
import dev.wander.android.opentagviewer.db.datastore.UserAuthDataStore;
import dev.wander.android.opentagviewer.db.repo.UserAuthRepository;
import dev.wander.android.opentagviewer.util.android.AppCryptographyUtil;

/** A stored sign-in, without which a widget shows nothing. It cannot be used for anything. */
final class SomebodySignedIn {
    private final Context context = getInstrumentation().getTargetContext();
    private DeviceStateGuard guard;

    void signIn() {
        this.guard = DeviceStateGuard.capture(this.context);
        this.repository().storeUserAuth("{\"not\":\"a restorable account\"}"
                .getBytes(StandardCharsets.UTF_8)).blockingAwait();
    }

    /** As every way of signing out in the app ends. */
    void signOut() {
        this.repository().clearUser().blockingAwait();
    }

    private UserAuthRepository repository() {
        return new UserAuthRepository(
                UserAuthDataStore.getInstance(this.context), new AppCryptographyUtil());
    }

    void putItBack() {
        if (this.guard != null) {
            this.guard.restore();
        }
    }
}
