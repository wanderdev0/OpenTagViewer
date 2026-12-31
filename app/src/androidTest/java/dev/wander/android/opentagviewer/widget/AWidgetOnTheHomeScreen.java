package dev.wander.android.opentagviewer.widget;

import static androidx.test.platform.app.InstrumentationRegistry.getInstrumentation;

import static org.junit.Assume.assumeTrue;

import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.BitmapDrawable;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import dev.wander.android.opentagviewer.R;

/**
 * A home screen with one map widget on it, as far as Android and the app can tell.
 *
 * <p>The real way round: bound through Android's own widget service, updated through it, and read
 * from the view a launcher would show. So a view type or a method a widget may not use fails here.
 */
final class AWidgetOnTheHomeScreen {
    private static final int HOST = 7100;

    private final Context context = getInstrumentation().getTargetContext();
    private final AppWidgetManager manager = AppWidgetManager.getInstance(this.context);
    private AppWidgetHost host;
    private AppWidgetHostView view;
    private int id;

    AWidgetOnTheHomeScreen place() {
        assumeTrue("this device has no widgets", this.manager != null && this.context
                .getPackageManager().hasSystemFeature(PackageManager.FEATURE_APP_WIDGETS));
        // What the system asks the user before another launcher may place widgets.
        shell("appwidget grantbind --package " + this.context.getPackageName() + " --user 0");
        getInstrumentation().runOnMainSync(() -> {
            this.host = new AppWidgetHost(this.context, HOST);
            this.host.deleteHost();
            this.host = new AppWidgetHost(this.context, HOST);
            this.host.startListening();
            this.id = this.host.allocateAppWidgetId();
        });
        assumeTrue("this device does not let a test place a widget",
                this.manager.bindAppWidgetIdIfAllowed(this.id,
                        new ComponentName(this.context, MapWidgetProvider.class)));
        getInstrumentation().runOnMainSync(() -> this.view = this.host.createView(
                this.context, this.id, this.manager.getAppWidgetInfo(this.id)));
        return this;
    }

    int id() {
        return this.id;
    }

    void remove() {
        if (this.host != null) {
            getInstrumentation().runOnMainSync(() -> {
                this.host.stopListening();
                this.host.deleteHost();
            });
        }
        shell("appwidget revokebind --package " + this.context.getPackageName() + " --user 0");
    }

    private static void shell(final String command) {
        try (ParcelFileDescriptor said =
                     getInstrumentation().getUiAutomation().executeShellCommand(command);
             InputStream all = new ParcelFileDescriptor.AutoCloseInputStream(said)) {
            // Read to the end, because that is when the command is.
            while (all.read() != -1) {
                continue;
            }
        } catch (final IOException e) {
            throw new AssertionError(e);
        }
    }

    // ------------------------------------------------------------------ what somebody would see

    boolean showsAPicture() {
        final boolean[] found = {false};
        getInstrumentation().runOnMainSync(() -> {
            for (final int picture : new int[]{
                    R.id.map_widget_picture_day, R.id.map_widget_picture_night}) {
                final ImageView image = this.view.findViewById(picture);
                found[0] |= image != null && image.getVisibility() == View.VISIBLE
                        && image.getDrawable() instanceof BitmapDrawable;
            }
        });
        return found[0];
    }

    /** The names in the legend, and "+N" if there is one. */
    List<String> names() {
        final List<String> names = new ArrayList<>();
        getInstrumentation().runOnMainSync(() -> {
            final ArrayList<View> found = new ArrayList<>();
            final View legend = this.view.findViewById(R.id.map_widget_legend);
            if (legend != null && legend.getVisibility() == View.VISIBLE) {
                collect(legend, R.id.map_widget_entry, found);
            }
            for (final View entry : found) {
                if (entry.getVisibility() == View.VISIBLE) {
                    names.add(((TextView) entry.findViewById(R.id.map_widget_entry_name))
                            .getText().toString());
                }
            }
        });
        return names;
    }

    String status() {
        final String[] text = {null};
        getInstrumentation().runOnMainSync(() -> {
            final TextView status = this.view.findViewById(R.id.map_widget_status);
            text[0] = status == null ? null : status.getText().toString();
        });
        return text[0];
    }

    static void collect(final View in, final int id, final List<View> found) {
        if (in.getId() == id) {
            found.add(in);
        }
        if (in instanceof ViewGroup) {
            final ViewGroup group = (ViewGroup) in;
            for (int i = 0; i < group.getChildCount(); i++) {
                collect(group.getChildAt(i), id, found);
            }
        }
    }
}
