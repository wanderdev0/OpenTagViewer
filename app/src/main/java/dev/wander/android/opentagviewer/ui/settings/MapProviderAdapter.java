package dev.wander.android.opentagviewer.ui.settings;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import androidx.annotation.LayoutRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.color.MaterialColors;

import java.util.List;
import java.util.Map;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ui.maps.AppleWebMapProvider;

/**
 * The maps to choose from, for both places that offer them: a dropdown on the sign-in page and a
 * dialog in Settings. One this phone cannot show is greyed out, with the reason under its name. Only
 * the name is: the reason has to stay readable.
 */
@SuppressLint("PrivateResource") // The rows those two would use by themselves.
public final class MapProviderAdapter extends ArrayAdapter<String> {
    public static final int DROPDOWN_ROW = com.google.android.material.R.layout.m3_auto_complete_simple_item;
    public static final int DIALOG_ROW =
            com.google.android.material.R.layout.mtrl_alert_select_dialog_singlechoice;

    private static final int GREYED_OUT = 97; // of 255, the 38 % Material uses
    private static final float REASON_SIZE = 0.8f;

    /** What each unavailable map needs, by the name it has in the list. */
    private final Map<String, String> missing;

    @VisibleForTesting
    MapProviderAdapter(final Context context, @LayoutRes final int row, final List<String> names,
                       final Map<String, String> missing) {
        super(context, row, names);
        this.missing = missing;
    }

    public static MapProviderAdapter forThisPhone(final Context context, @LayoutRes final int row,
                                                  final List<String> names) {
        return new MapProviderAdapter(context, row, names, missingOnThisPhone(context));
    }

    /** What each map this phone cannot show needs, by the name it has in the list. */
    private static Map<String, String> missingOnThisPhone(final Context context) {
        return AppleWebMapProvider.isAvailable(context)
                ? Map.of()
                : Map.of(context.getString(R.string.map_provider_apple_web),
                        context.getString(R.string.map_provider_needs_webview));
    }

    @Override
    public boolean areAllItemsEnabled() {
        return this.missing.isEmpty();
    }

    @Override
    public boolean isEnabled(final int position) {
        return !this.missing.containsKey(this.getItem(position));
    }

    @NonNull
    @Override
    public View getView(final int position, @Nullable final View recycled, @NonNull final ViewGroup parent) {
        final TextView row = (TextView) super.getView(position, recycled, parent);
        final String reason = this.missing.get(this.getItem(position));
        row.setEnabled(reason == null);
        if (reason != null) {
            final int grey = ColorUtils.setAlphaComponent(row.getTextColors().getDefaultColor(), GREYED_OUT);
            final int readable = MaterialColors.getColor(
                    row, com.google.android.material.R.attr.colorOnSurfaceVariant);
            final SpannableStringBuilder text = new SpannableStringBuilder()
                    .append(row.getText(), new ForegroundColorSpan(grey), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    .append('\n');
            final int start = text.length();
            text.append(reason, new RelativeSizeSpan(REASON_SIZE), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new ForegroundColorSpan(readable), start, text.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            row.setMaxLines(3);
            row.setText(text);
        }
        return row;
    }
}
