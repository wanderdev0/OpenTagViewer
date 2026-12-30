package dev.wander.android.opentagviewer.ui.settings;

import android.app.Activity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import dev.wander.android.opentagviewer.R;

/**
 * Says what iOS Maps depends on, when somebody picks it. Shared for the same reason as
 * {@link AmapApiKeyDialog}: the map can be picked on the sign-in page and in Settings.
 */
public final class AppleWebMapDialog {

    private AppleWebMapDialog() {}

    /**
     * @param onUse    the user wants the map
     * @param onCancel the user does not, so the map they had stays
     */
    public static void show(final Activity activity, final Runnable onUse, final Runnable onCancel) {
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.map_provider_apple_web)
                .setMessage(R.string.map_provider_apple_web_about)
                .setPositiveButton(R.string.map_provider_apple_web_use, (dialog, which) -> onUse.run())
                .setNegativeButton(R.string.cancel, (dialog, which) -> onCancel.run())
                .setOnCancelListener(dialog -> onCancel.run())
                .show();
    }
}
