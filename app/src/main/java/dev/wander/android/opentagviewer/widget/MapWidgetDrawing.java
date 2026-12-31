package dev.wander.android.opentagviewer.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.SizeF;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.python.AppDependencies;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Refusal;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Trigger;
import dev.wander.android.opentagviewer.widget.AppleRequestGate.Verdict;
import dev.wander.android.opentagviewer.widget.MapWidgetStore.Answer;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Draws one widget from the database, for the home screen or for the preview on its settings
 * screen. Both come through here, so the preview is the widget and not a likeness of it.
 *
 * <p>Asks Apple nothing, ever. Blocks, so not on the main thread.
 */
final class MapWidgetDrawing {
    private static final String TAG = MapWidgetDrawing.class.getSimpleName();

    @Getter
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    static final class Drawn {
        private final RemoteViews views;
        private final StatusLine status;
        private final List<String> tagIds;
        /** Whether part of the map is missing. */
        private final boolean incomplete;
    }

    private final Context context;
    private final int widgetId;
    private final MapWidgetSettings settings;
    private final MapWidgetStore store;
    private final WidgetTexts texts;

    MapWidgetDrawing(@NonNull final Context context, final int widgetId,
                     @NonNull final MapWidgetSettings settings) {
        this.context = context.getApplicationContext();
        this.widgetId = widgetId;
        this.settings = settings;
        this.store = new MapWidgetStore(this.context);
        this.texts = new WidgetTexts(this.context);
    }

    /**
     * Bring in the map tiles that {@link #draw} will need. Can take the better part of a minute, so
     * nothing else may be made to wait for it: call it before taking any lock.
     */
    void bringInTheMap(@NonNull final List<SizeF> sizes, @NonNull final Tiles.Use use,
                       @NonNull final BooleanSupplier isOver) {
        final List<MapLook> looks = MapLook.of(this.settings.getMapStyle());
        if (use == Tiles.Use.STORED || !looks.get(0).isTiled()
                || StoredLogin.idOf(this.context) == null) {
            return;
        }
        final long now = System.currentTimeMillis();
        final List<TagOnMap> tags = this.tags(now);
        final Tiles tiles = new Tiles(AppDependencies.mapTiles(this.context), use,
                SystemClock::elapsedRealtime, isOver);
        for (final SizeF size : sizes) {
            final WidgetPlan plan = this.plan(size, tags.size());
            tiles.bringIn(MapPicture.tilesFor(this.budget(plan, this.bytes(sizes, looks, 1)),
                    plan.getWidthDp(), this.settings, tags));
        }
    }

    private long start(final long now) {
        return this.settings.getPeriod().start(now, TimeZone.getDefault());
    }

    private List<TagOnMap> tags(final long now) {
        return new WidgetTags(this.context).onMap(this.settings, this.start(now), now);
    }

    private long bytes(final List<SizeF> sizes, final List<MapLook> looks, final double share) {
        final DisplayMetrics screen = this.context.getResources().getDisplayMetrics();
        return (long) (PictureBudget.total(screen.widthPixels, screen.heightPixels) * share
                / (sizes.size() * looks.size()));
    }

    /**
     * From what is on this phone, and never longer than that takes.
     *
     * @param updatingFor how much longer to say "Updating", in milliseconds, or 0 not to
     * @param share how much of the memory a widget's pictures may take to use, 1 for all of it
     */
    Drawn draw(@NonNull final List<SizeF> sizes, final long updatingFor, final double share) {
        final String login = StoredLogin.idOf(this.context);
        if (login == null) {
            // As in the app itself, which shows nobody a position before they have signed in.
            return new Drawn(this.blank(R.string.map_widget_sign_in), StatusLine.signedOut(),
                    List.of(), false);
        }

        final long now = System.currentTimeMillis();
        final long start = this.start(now);
        final List<TagOnMap> tags = this.tags(now);
        final List<MapLook> looks = MapLook.of(this.settings.getMapStyle());
        final StoredTiles tiles = AppDependencies.mapTiles(this.context);

        final long bytes = this.bytes(sizes, looks, share);
        final Map<SizeF, List<Bitmap>> pictures = new LinkedHashMap<>();
        boolean incomplete = false;
        for (final SizeF size : sizes) {
            final WidgetPlan plan = this.plan(size, tags.size());
            final List<Bitmap> each = new ArrayList<>();
            for (final MapLook look : looks) {
                final MapPicture.Drawn drawn = MapPicture.draw(this.budget(plan, bytes),
                        plan.getWidthDp(), this.settings, look, tags, tiles, start, now);
                each.add(drawn.getPicture());
                incomplete |= drawn.isIncomplete();
            }
            pictures.put(size, each);
        }

        final StatusLine status = this.status(login, tags, incomplete, updatingFor, now);
        final Map<SizeF, RemoteViews> views = new LinkedHashMap<>();
        for (final SizeF size : sizes) {
            views.put(size, this.views(size, tags, looks, pictures.get(size),
                    this.texts.status(status, now), now));
        }
        return new Drawn(together(sizes, views), status,
                tags.stream().map(TagOnMap::getBeaconId).collect(Collectors.toList()), incomplete);
    }

    /** The widget without a picture and without a single tag, for when what it shows is gone. */
    RemoteViews blank(@StringRes final int status) {
        return this.views(new SizeF(1, 1), List.of(), MapLook.of(this.settings.getMapStyle()), null,
                this.texts.of(status), 0L);
    }

    private RemoteViews views(final SizeF size, final List<TagOnMap> tags,
                              final List<MapLook> looks, final List<Bitmap> pictures,
                              final String status, final long now) {
        return MapWidgetViews.builder().context(this.context).widgetId(this.widgetId)
                .texts(this.texts).plan(this.plan(size, tags.size())).looks(looks)
                .pictures(pictures).tags(tags).status(status).now(now).build().build();
    }

    /** Without the list, the map gets its height. */
    private WidgetPlan plan(final SizeF size, final int tags) {
        return WidgetPlan.of(Math.round(size.getWidth()), Math.round(size.getHeight()),
                this.settings.isTagList() ? tags : 0);
    }

    private PictureBudget budget(final WidgetPlan plan, final long bytes) {
        final float density = this.context.getResources().getDisplayMetrics().density;
        return PictureBudget.of(Math.round(plan.getWidthDp() * density),
                Math.round(plan.mapHeightDp() * density), bytes);
    }

    /** One set of views that the launcher picks a size from. */
    private static RemoteViews together(final List<SizeF> sizes, final Map<SizeF, RemoteViews> views) {
        if (sizes.size() == 1) {
            return views.get(sizes.get(0));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new RemoteViews(views);
        }
        // WidgetSizes puts upright first.
        return new RemoteViews(views.get(sizes.get(1)), views.get(sizes.get(0)));
    }

    private StatusLine status(final String login, final List<TagOnMap> tags,
                              final boolean incomplete, final long updatingFor, final long now) {
        final AppleRequestGate gate = PhoneGate.of(this.context);
        final Verdict verdict = gate.check(Trigger.MANUAL, login);
        final Answer answer = this.store.answer(this.widgetId);
        final StatusLine status = StatusLine.of(StatusLine.Facts.builder()
                .now(now)
                .hasTags(!tags.isEmpty())
                .hasPositions(tags.stream().anyMatch(tag -> tag.getNewest() != null))
                .mapIncomplete(incomplete)
                .updatingUntil(updatingFor > 0 ? now + updatingFor : 0L)
                .sessionEnded(verdict.getRefusal() == Refusal.NEEDS_SIGN_IN)
                .canBeUpdated(tags.stream().anyMatch(TagOnMap::isAskedAbout))
                .lastUpdated(LastUpdate.of(tags))
                .pausedSince(gate.pausedSince())
                .pausedUntil(verdict.getUntil())
                .answer(answer == null ? null : answer.getOutcome())
                .answeredAt(answer == null ? 0L : answer.getAt())
                .answerUntil(answer == null ? 0L : answer.getUntil())
                .build());
        Log.d(TAG, "Widget " + this.widgetId + ": " + status.getState());
        return status;
    }
}
