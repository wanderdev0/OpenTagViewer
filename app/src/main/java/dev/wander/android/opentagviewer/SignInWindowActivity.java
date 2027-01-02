package dev.wander.android.opentagviewer;

import android.os.Bundle;
import android.view.View;
import android.view.ViewTreeObserver;

/**
 * The sign-in screen as a window over the map that is already open.
 *
 * <p>{@link AppleLoginActivity} in everything but its theme, which lets the map behind it show.
 * A class of its own because Android reads that from the manifest, and the screen the launcher
 * opens has to stay opaque: a see-through one gets no starting window, so the app would seem to
 * take longer to open for everybody who is already signed in.
 */
public class SignInWindowActivity extends AppleLoginActivity {
    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final View window = this.getWindow().getDecorView();
        window.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                window.getViewTreeObserver().removeOnPreDrawListener(this);
                MapsActivity.signInWindowIsReady();
                return true;
            }
        });
    }

    @Override
    protected boolean isOverTheMap() {
        return true;
    }
}
