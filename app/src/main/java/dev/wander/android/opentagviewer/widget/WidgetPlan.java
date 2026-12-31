package dev.wander.android.opentagviewer.widget;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * What fits in a widget of a given size: the map on top, below it the status line, below that as
 * many tags as there is room for.
 *
 * <p>The heights are fixed in {@code widget_map_*.xml}, and repeated here because the picture has
 * to be drawn before the launcher lays anything out.
 */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
final class WidgetPlan {
    static final int STATUS_DP = 26;
    static final int ENTRY_DP = 40;
    private static final int LEGEND_PADDING_DP = 4;
    /** Narrower than this and a name is cut to a few letters. */
    private static final int ENTRY_WIDTH_DP = 120;
    private static final int MOST_COLUMNS = 3;
    /** The map stays at least this high, and never less than half of the widget. */
    private static final int LEAST_MAP_DP = 90;

    private final int widthDp;
    private final int heightDp;
    private final int columns;
    private final int rows;
    /** How many tags are named. */
    private final int named;
    /** How many are only counted, in the last place: "+3". */
    private final int more;

    static WidgetPlan of(final int widthDp, final int heightDp, final int tags) {
        final int columns = Math.max(1, Math.min(MOST_COLUMNS, widthDp / ENTRY_WIDTH_DP));
        final int spare = heightDp - STATUS_DP - LEGEND_PADDING_DP
                - Math.max(LEAST_MAP_DP, heightDp / 2);
        final int rowsWanted = (tags + columns - 1) / columns;
        final int fitting = Math.max(0, Math.min(rowsWanted, spare / ENTRY_DP));
        // One place for several tags would only say "+5". The map has more use for the height.
        final int rows = fitting * columns < 2 && tags > 1 ? 0 : fitting;
        final int places = rows * columns;
        final int named = tags <= places ? tags : Math.max(0, places - 1);
        return new WidgetPlan(widthDp, heightDp, columns, rows, named, rows == 0 ? 0 : tags - named);
    }

    int mapHeightDp() {
        final int legend = this.rows == 0 ? 0 : this.rows * ENTRY_DP + LEGEND_PADDING_DP;
        return Math.max(1, this.heightDp - STATUS_DP - legend);
    }
}
