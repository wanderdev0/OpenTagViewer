package dev.wander.android.opentagviewer.python;

import android.content.Context;

import dev.wander.android.opentagviewer.anisette.AnisetteSource;
import dev.wander.android.opentagviewer.db.repo.model.AppleUserData;
import dev.wander.android.opentagviewer.db.repo.model.UserSettings;
import io.reactivex.rxjava3.core.Observable;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Bringing the stored sign-in back to life, for the map and for the widget.
 *
 * <p>One place, so both restore onto the same machine: a session only works with the Anisette it
 * was signed in with (AGENTS.md rule 21).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AccountRestore {

    /**
     * The Anisette a stored session belongs to.
     *
     * <p>Somebody is signed in here, so an unchosen mode keeps them on whatever already works:
     * switching would present Apple with a different machine.
     */
    public static AnisetteSource anisetteFor(final Context context, final UserSettings settings) {
        return AppDependencies.anisette(context, settings, true);
    }

    public static Observable<PythonAppleAccount> restore(
            final Context context, final UserSettings settings, final AppleUserData stored) {
        return restore(stored, anisetteFor(context, settings));
    }

    /** With an Anisette from {@link #anisetteFor} that the caller has already looked at. */
    public static Observable<PythonAppleAccount> restore(
            final AppleUserData stored, final AnisetteSource anisette) {
        return PythonAuthService.restoreAccount(stored, anisette);
    }
}
