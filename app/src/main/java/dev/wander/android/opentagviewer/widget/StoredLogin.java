package dev.wander.android.opentagviewer.widget;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.Nullable;

import java.security.MessageDigest;
import java.util.Optional;

import dev.wander.android.opentagviewer.db.datastore.UserAuthDataStore;
import dev.wander.android.opentagviewer.db.repo.UserAuthRepository;
import dev.wander.android.opentagviewer.db.repo.model.AppleUserData;
import dev.wander.android.opentagviewer.util.android.AppCryptographyUtil;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Which sign-in is stored on this phone, without saying whose. Blocks. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class StoredLogin {
    private static final String TAG = StoredLogin.class.getSimpleName();

    static Optional<AppleUserData> read(final Context context) {
        return Patient.first(new UserAuthRepository(
                UserAuthDataStore.getInstance(context.getApplicationContext()),
                new AppCryptographyUtil()).getUserAuth());
    }

    /**
     * Different after every sign-in, and null when signed out.
     *
     * <p>A digest of the encrypted bytes, which are never the same twice. So it changes even when
     * the same person signs in again, and tells nobody anything.
     */
    @Nullable
    static String idOf(final Context context) {
        try {
            final Optional<AppleUserData> stored = read(context);
            return stored.isPresent() ? idOf(stored.get()) : null;
        } catch (final Exception e) {
            Log.w(TAG, "The stored sign-in is unreadable; treating it as signed out", e);
            return null;
        }
    }

    static String idOf(final AppleUserData stored) throws Exception {
        return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(stored.getData()),
                Base64.NO_WRAP);
    }
}
