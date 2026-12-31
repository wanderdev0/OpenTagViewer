package dev.wander.android.opentagviewer.widget;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.ContextThemeWrapper;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.data.model.BeaconInformation;
import dev.wander.android.opentagviewer.ui.BeaconIcon;

/** A tag's emoji, or the icon the rest of the app shows for a tag without one. */
final class TagBadge implements TagOnMap.Badge {
    private final Context context;
    private final BeaconInformation tag;

    TagBadge(@NonNull final Context context, @NonNull final BeaconInformation tag) {
        this.context = context;
        this.tag = tag;
    }

    @Override
    public void draw(final Canvas canvas, final MapLook look, final int colour,
                     final float centreX, final float centreY, final float size) {
        if (this.tag.isEmojiFilled()) {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextSize(size * 0.85f);
            paint.setTextAlign(Paint.Align.CENTER);
            // An "emoji" can be plain letters, which would otherwise be black on black.
            paint.setColor(colour);
            final Paint.FontMetrics metrics = paint.getFontMetrics();
            canvas.drawText(this.tag.getEmoji(), centreX,
                    centreY - (metrics.ascent + metrics.descent) / 2f, paint);
            return;
        }

        final int id = BeaconIcon.forBeacon(this.tag);
        final Drawable icon = AppCompatResources.getDrawable(themed(this.context, look.isDark()), id);
        if (icon == null) {
            return;
        }
        final Drawable own = icon.mutate();
        // This one brings its own colours, and one flat colour over it leaves a blob.
        if (id != R.drawable.findmy_accessory) {
            own.setTint(colour);
        }
        own.setBounds(Math.round(centreX - size / 2), Math.round(centreY - size / 2),
                Math.round(centreX + size / 2), Math.round(centreY + size / 2));
        own.draw(canvas);
    }

    /** The app's theme by day or by night, whatever the phone is in now. */
    private static Context themed(final Context context, final boolean dark) {
        final Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return new ContextThemeWrapper(
                context.createConfigurationContext(configuration), R.style.Theme_OpenTagViewer);
    }
}
