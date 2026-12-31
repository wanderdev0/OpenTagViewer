package dev.wander.android.opentagviewer.widget;

import android.appwidget.AppWidgetManager;
import android.os.Build;
import android.os.Bundle;
import android.util.SizeF;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Which sizes, in dp, a widget is shown at: usually one upright and one sideways. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class WidgetSizes {
    private static final SizeF USUAL = new SizeF(320, 230);
    /** A foldable reports four. More would leave too little memory for each. */
    private static final int MOST = 4;

    /** At least one. The first is the one to preview. */
    static List<SizeF> of(@NonNull final Bundle options) {
        final List<SizeF> sizes = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            final List<SizeF> reported = options.getParcelableArrayList(
                    AppWidgetManager.OPTION_APPWIDGET_SIZES);
            if (reported != null) {
                for (final SizeF size : reported) {
                    add(sizes, size.getWidth(), size.getHeight());
                }
            }
        }
        if (sizes.isEmpty()) {
            // Upright is the narrow and high one of the two extremes, sideways the other.
            add(sizes, options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT));
            add(sizes, options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH),
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT));
        }
        if (sizes.isEmpty()) {
            sizes.add(USUAL);
        }
        return sizes.subList(0, Math.min(MOST, sizes.size()));
    }

    private static void add(final List<SizeF> sizes, final float width, final float height) {
        final SizeF size = new SizeF(width, height);
        if (width > 0 && height > 0 && !sizes.contains(size)) {
            sizes.add(size);
        }
    }
}
