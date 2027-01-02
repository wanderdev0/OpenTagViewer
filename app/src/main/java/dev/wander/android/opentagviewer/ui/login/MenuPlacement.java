package dev.wander.android.opentagviewer.ui.login;

/** Where a menu goes when the choice already made is to lie on the row it was opened from. */
final class MenuPlacement {
    private MenuPlacement() {
    }

    /**
     * The menu's top edge, with the selected choice centred on the row.
     *
     * <p>Moved only as far as it takes to stay between the two edges, so a choice near the end of
     * a long list does not push the menu off the top of the screen. A menu taller than the space
     * starts at the top edge and scrolls.
     */
    static int top(final int rowTop, final int rowHeight, final int choiceHeight,
                   final int selected, final int count, final int topEdge, final int bottomEdge) {
        final int wanted = rowTop + (rowHeight - choiceHeight) / 2 - selected * choiceHeight;
        final int lowest = bottomEdge - count * choiceHeight;
        return Math.max(topEdge, Math.min(wanted, lowest));
    }
}
