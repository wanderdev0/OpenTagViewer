package dev.wander.android.opentagviewer.ui.login;

import android.animation.ValueAnimator;
import android.graphics.Outline;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

import androidx.interpolator.view.animation.FastOutSlowInInterpolator;

/**
 * Opens a menu outwards from the row it belongs to, as if the field itself were growing.
 *
 * <p>Only the outline moves. The choices are laid out at their final place before the first frame,
 * so the text never stretches, and with animations turned off the menu is simply there.
 */
final class MenuReveal {
    private static final long DURATION_MS = 240L;

    private MenuReveal() {
    }

    /**
     * @param list   the menu's list, already showing
     * @param from   top of the strip the menu grows out of, in pixels from the menu's own top
     * @param height height of that strip
     * @param radius corner radius of the menu
     */
    static void open(final View list, final int from, final int height, final float radius) {
        final boolean still = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !ValueAnimator.areAnimatorsEnabled();
        final View window = list.getRootView();
        final View menu = window instanceof ViewGroup && ((ViewGroup) window).getChildCount() > 0
                ? ((ViewGroup) window).getChildAt(0) : window;

        final float[] opened = {still ? 1f : 0f};
        menu.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(final View view, final Outline outline) {
                final int full = view.getHeight();
                final int start = Math.max(0, Math.min(from, full - height));
                outline.setRoundRect(0, Math.round(start * (1f - opened[0])), view.getWidth(),
                        Math.round(start + height + (full - start - height) * opened[0]), radius);
            }
        });
        // Kept once open too: it is what rounds the highlight of the first and last choice.
        menu.setClipToOutline(true);
        if (still) {
            return;
        }

        final ValueAnimator opening = ValueAnimator.ofFloat(0f, 1f);
        opening.setDuration(DURATION_MS);
        opening.setInterpolator(new FastOutSlowInInterpolator());
        opening.addUpdateListener(animation -> {
            opened[0] = (float) animation.getAnimatedValue();
            menu.invalidateOutline();
        });
        opening.start();
    }
}
