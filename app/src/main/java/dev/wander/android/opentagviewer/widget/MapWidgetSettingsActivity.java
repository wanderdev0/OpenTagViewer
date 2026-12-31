package dev.wander.android.opentagviewer.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.SizeF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.databinding.DataBindingUtil;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.data.model.BeaconInformation;
import dev.wander.android.opentagviewer.databinding.ActivityMapWidgetSettingsBinding;
import dev.wander.android.opentagviewer.ui.BeaconIcon;
import dev.wander.android.opentagviewer.ui.compat.WindowPaddingUtil;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.MapStyle;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.MapWidgetSettingsBuilder;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.Period;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.Thickness;

/**
 * The settings of one map widget. Android opens it when a widget is placed, and the button on the
 * widget opens it again.
 *
 * <p>Every choice redraws the preview from the database. Nothing here asks Apple anything; the
 * preview may download map tiles, because somebody is looking at it.
 */
public class MapWidgetSettingsActivity extends AppCompatActivity {
    private static final String TAG = MapWidgetSettingsActivity.class.getSimpleName();

    private static final String SETTINGS = "settings";
    /** So that a high widget leaves room for the choices. */
    private static final float MOST_OF_THE_SCREEN = 0.36f;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ActivityMapWidgetSettingsBinding binding;
    private MapWidgetStore store;
    private int widgetId;
    private MapWidgetSettings settings;
    @Nullable
    private List<BeaconInformation> tags;
    /** Counts previews asked for, so that only the last one is drawn. */
    private volatile int wantedPreview;

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        this.widgetId = this.getIntent().getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        // First, whatever happens next: leaving without saving must not place a widget.
        this.setResult(RESULT_CANCELED, this.result());
        if (!this.isOneOfOurs()) {
            Log.w(TAG, "Opened for something that is not a map widget");
            this.finish();
            return;
        }

        this.store = new MapWidgetStore(this);
        this.settings = savedInstanceState == null ? this.store.settings(this.widgetId)
                : MapWidgetSettings.fromJson(savedInstanceState.getString(SETTINGS));

        this.binding = DataBindingUtil.setContentView(this, R.layout.activity_map_widget_settings);
        WindowPaddingUtil.insetForSystemBars(this.binding.getRoot());
        this.binding.setHandleClickBack(this::finish);
        this.binding.mapWidgetSettingsCancel.setOnClickListener(view -> this.finish());
        this.binding.mapWidgetSettingsSave.setOnClickListener(view -> this.save());

        this.showChoices();
        this.loadTags();
        // Once the preview knows how wide it can be.
        this.binding.mapWidgetSettingsPreview.post(this::drawPreview);
    }

    private Intent result() {
        return new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, this.widgetId);
    }

    private boolean isOneOfOurs() {
        final AppWidgetProviderInfo info =
                AppWidgetManager.getInstance(this).getAppWidgetInfo(this.widgetId);
        return info != null && MapWidgetProvider.class.getName().equals(info.provider.getClassName());
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle state) {
        super.onSaveInstanceState(state);
        if (this.settings != null) {
            state.putString(SETTINGS, this.settings.toJson());
        }
    }

    @Override
    protected void onDestroy() {
        this.worker.shutdownNow();
        super.onDestroy();
    }

    private void showChoices() {
        final Map<Period, String> periods = new LinkedHashMap<>();
        periods.put(Period.NEWEST, this.getString(R.string.map_widget_period_newest));
        periods.put(Period.TODAY, this.getString(R.string.today));
        periods.put(Period.DAY, this.getString(R.string.map_widget_period_day));
        periods.put(Period.THREE_DAYS, this.getString(R.string.map_widget_period_three_days));
        periods.put(Period.WEEK, this.getString(R.string.map_widget_period_week));
        this.offer(this.binding.mapWidgetSettingsPeriod, periods, this.settings.getPeriod(),
                MapWidgetSettingsBuilder::period);

        final Map<MapStyle, String> styles = new LinkedHashMap<>();
        styles.put(MapStyle.SYSTEM, this.getString(R.string.map_widget_style_system));
        styles.put(MapStyle.STANDARD, this.getString(R.string.map_widget_style_standard));
        styles.put(MapStyle.DARK, this.getString(R.string.map_widget_style_dark));
        styles.put(MapStyle.GREY, this.getString(R.string.map_widget_style_grey));
        styles.put(MapStyle.MUTED, this.getString(R.string.map_widget_style_muted));
        styles.put(MapStyle.NONE, this.getString(R.string.map_widget_style_none));
        this.offer(this.binding.mapWidgetSettingsStyle, styles, this.settings.getMapStyle(),
                MapWidgetSettingsBuilder::mapStyle);

        final Map<MapWidgetSettings.View, String> views = new LinkedHashMap<>();
        views.put(MapWidgetSettings.View.EVERYTHING,
                this.getString(R.string.map_widget_view_everything));
        views.put(MapWidgetSettings.View.NEWEST_POSITION,
                this.getString(R.string.map_widget_view_newest));
        this.offer(this.binding.mapWidgetSettingsView, views, this.settings.getView(),
                MapWidgetSettingsBuilder::view);

        final Map<Thickness, String> thicknesses = new LinkedHashMap<>();
        thicknesses.put(Thickness.THIN, this.getString(R.string.map_widget_thin));
        thicknesses.put(Thickness.NORMAL, this.getString(R.string.map_widget_normal));
        thicknesses.put(Thickness.THICK, this.getString(R.string.map_widget_thick));
        this.offer(this.binding.mapWidgetSettingsThickness, thicknesses,
                this.settings.getThickness(), MapWidgetSettingsBuilder::thickness);

        final Map<Integer, String> intervals = new LinkedHashMap<>();
        for (final int hours : MapWidgetSettings.REFRESH_HOURS) {
            intervals.put(hours, this.describe(hours));
        }
        this.offer(this.binding.mapWidgetSettingsAutomatic, intervals,
                this.settings.getRefreshHours(), MapWidgetSettingsBuilder::refreshHours);

        this.binding.mapWidgetSettingsNames.setChecked(this.settings.isNamesOnMap());
        this.binding.mapWidgetSettingsNames.setOnCheckedChangeListener((button, on) ->
                this.change(this.settings.toBuilder().namesOnMap(on)));
        this.binding.mapWidgetSettingsTagList.setChecked(this.settings.isTagList());
        this.binding.mapWidgetSettingsTagList.setOnCheckedChangeListener((button, on) ->
                this.change(this.settings.toBuilder().tagList(on)));
        this.binding.mapWidgetSettingsAllTags.setChecked(this.settings.getOnlyTags() == null);
        this.binding.mapWidgetSettingsAllTags.setOnCheckedChangeListener((button, all) ->
                this.chooseAll(all));
    }

    private String describe(final int hours) {
        if (hours == 0) {
            return this.getString(R.string.map_widget_automatic_off);
        }
        return hours == 1 ? this.getString(R.string.map_widget_every_hour)
                : this.getString(R.string.map_widget_every_hours, hours);
    }

    private <T> void offer(final ChipGroup group, final Map<T, String> options, final T chosen,
                           final BiFunction<MapWidgetSettingsBuilder, T, MapWidgetSettingsBuilder> set) {
        for (final Map.Entry<T, String> option : options.entrySet()) {
            final Chip chip = (Chip) this.getLayoutInflater()
                    .inflate(R.layout.map_widget_option_chip, group, false);
            chip.setId(View.generateViewId());
            // The choice is kept with the settings. A chip's id is new after every rotation, so
            // what the view would save about itself belongs to nobody.
            chip.setSaveEnabled(false);
            chip.setText(option.getValue());
            chip.setChecked(option.getKey().equals(chosen));
            chip.setOnClickListener(view ->
                    this.change(set.apply(this.settings.toBuilder(), option.getKey())));
            group.addView(chip);
        }
    }

    private void change(final MapWidgetSettingsBuilder changed) {
        final MapWidgetSettings before = this.settings;
        this.settings = changed.build();
        if (!this.settings.equals(before)) {
            this.showCost();
            this.drawPreview();
        }
    }

    private void loadTags() {
        this.worker.execute(() -> {
            final List<BeaconInformation> all;
            try {
                // Nobody signed in sees the tags in the app either.
                all = StoredLogin.idOf(this) == null ? List.of() : new WidgetTags(this).all();
            } catch (final RuntimeException e) {
                Log.e(TAG, "Could not read the tags to choose from", e);
                return;
            }
            this.runOnUiThread(() -> {
                if (!this.isDestroyed()) {
                    this.tags = all;
                    this.showTags();
                    this.showCost();
                }
            });
        });
    }

    private void chooseAll(final boolean all) {
        if (this.tags == null) {
            return;
        }
        // Starts from all of them, so that nothing vanishes from the preview by the switch alone.
        final Set<String> chosen = all ? null : this.tags.stream()
                .map(BeaconInformation::getBeaconId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        this.change(this.settings.toBuilder().onlyTags(chosen));
        this.showTags();
    }

    private void showTags() {
        final ViewGroup list = this.binding.mapWidgetSettingsTags;
        list.removeAllViews();
        if (this.settings.getOnlyTags() == null || this.tags == null) {
            return;
        }
        for (final BeaconInformation tag : this.tags) {
            final View row = this.getLayoutInflater()
                    .inflate(R.layout.map_widget_tag_row, list, false);
            this.showIcon(row, tag);
            final CheckBox chosen = row.findViewById(R.id.map_widget_tag_chosen);
            chosen.setSaveEnabled(false);
            chosen.setText(tag.getName());
            chosen.setChecked(this.settings.shows(tag.getBeaconId()));
            chosen.setOnCheckedChangeListener((button, on) -> this.choose(tag.getBeaconId(), on));
            row.setOnClickListener(view -> chosen.toggle());
            list.addView(row);
        }
    }

    private void showIcon(final View row, final BeaconInformation tag) {
        final TextView emoji = row.findViewById(R.id.map_widget_tag_emoji);
        final ImageView icon = row.findViewById(R.id.map_widget_tag_icon);
        emoji.setVisibility(tag.isEmojiFilled() ? View.VISIBLE : View.GONE);
        icon.setVisibility(tag.isEmojiFilled() ? View.GONE : View.VISIBLE);
        if (tag.isEmojiFilled()) {
            emoji.setText(tag.getEmoji());
        } else {
            BeaconIcon.applyTo(icon, tag);
        }
    }

    private void choose(final String beaconId, final boolean on) {
        final Set<String> chosen = this.settings.getOnlyTags() == null
                ? new LinkedHashSet<>() : new LinkedHashSet<>(this.settings.getOnlyTags());
        if (on) {
            chosen.add(beaconId);
        } else {
            chosen.remove(beaconId);
        }
        this.change(this.settings.toBuilder().onlyTags(chosen));
    }

    private void showCost() {
        if (this.tags == null) {
            return;
        }
        final List<MapWidgetSettings> all = IntStream.of(MapWidgets.ids(this))
                .filter(id -> id != this.widgetId)
                .mapToObj(this.store::settings)
                .collect(Collectors.toList());
        all.add(this.settings);
        final int perDay = RequestEstimate.perDay(this.tags.stream()
                .map(BeaconInformation::getBeaconId).collect(Collectors.toList()), all);
        final TextView cost = this.binding.mapWidgetSettingsCost;
        if (!this.settings.refreshesItself()) {
            cost.setText(R.string.map_widget_automatic_cost_none);
        } else if (RequestEstimate.isMoreThanAllowed(perDay)) {
            cost.setText(this.withNumber(R.string.map_widget_automatic_cost_capped,
                    AppleRequestGate.MAX_PER_DAY_AUTOMATIC));
        } else {
            cost.setText(this.withNumber(R.string.map_widget_automatic_cost, perDay));
        }
    }

    private String withNumber(@StringRes final int text, final int number) {
        return this.getString(text, number);
    }

    /**
     * Draw the widget as it would be, twice if need be: at once from what is stored, then with the
     * missing tiles.
     */
    private void drawPreview() {
        final int wanted = ++this.wantedPreview;
        final MapWidgetSettings shown = this.settings;
        final SizeF size = this.previewSize();
        this.worker.execute(() -> {
            for (final Tiles.Use use : new Tiles.Use[]{Tiles.Use.STORED, Tiles.Use.COMPLETE}) {
                if (wanted != this.wantedPreview) {
                    return;
                }
                final MapWidgetDrawing.Drawn drawn;
                try {
                    final MapWidgetDrawing drawing =
                            new MapWidgetDrawing(this, this.widgetId, shown);
                    drawing.bringInTheMap(List.of(size), use, () -> wanted != this.wantedPreview);
                    drawn = drawing.draw(List.of(size), 0L, 1);
                } catch (final RuntimeException | OutOfMemoryError e) {
                    Log.e(TAG, "Could not draw the preview", e);
                    return;
                }
                this.runOnUiThread(() -> {
                    if (wanted == this.wantedPreview && !this.isDestroyed()) {
                        this.show(drawn, size);
                    }
                });
                if (!drawn.isIncomplete()) {
                    return;
                }
            }
        });
    }

    /** The widget's own size, or as much of it as this screen has room for. */
    private SizeF previewSize() {
        final SizeF widget = WidgetSizes.of(
                AppWidgetManager.getInstance(this).getAppWidgetOptions(this.widgetId)).get(0);
        final DisplayMetrics screen = this.getResources().getDisplayMetrics();
        final View around = (View) this.binding.mapWidgetSettingsPreview.getParent();
        final float width = (around.getWidth() - around.getPaddingLeft()
                - around.getPaddingRight()) / screen.density;
        final float height = screen.heightPixels / screen.density * MOST_OF_THE_SCREEN;
        return new SizeF(Math.max(1, Math.min(width, widget.getWidth())),
                Math.max(1, Math.min(height, widget.getHeight())));
    }

    private void show(final MapWidgetDrawing.Drawn drawn, final SizeF size) {
        final FrameLayout preview = this.binding.mapWidgetSettingsPreview;
        final float density = this.getResources().getDisplayMetrics().density;
        preview.setLayoutParams(new FrameLayout.LayoutParams(
                Math.round(size.getWidth() * density), Math.round(size.getHeight() * density),
                Gravity.CENTER));
        // Through the application, which is in the system's light or dark mode as the home screen
        // is. This screen may be in the app's own.
        final Context likeTheHomeScreen = this.getApplicationContext();
        final View widget = drawn.getViews().apply(likeTheHomeScreen, preview);
        // It is a picture of a widget: its buttons would act on the one behind this screen.
        final View cover = new View(this);
        cover.setClickable(true);
        preview.removeAllViews();
        preview.addView(widget);
        preview.addView(cover);
    }

    private void save() {
        this.store.saveSettings(this.widgetId, this.settings);
        final Context app = this.getApplicationContext();
        final int id = this.widgetId;
        MapWidgetTriggers.watchWhatIsShown(app);
        MapWidgets.inBackground(() -> {
            MapWidgetJobs.matchToSettings(app);
            MapWidgets.draw(app, id);
            // Usually there already, from the preview. The widget itself can show more.
            MapWidgetJobs.loadMapsOf(app, id);
        });
        this.setResult(RESULT_OK, this.result());
        this.finish();
    }
}
