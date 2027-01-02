package dev.wander.android.opentagviewer.ui.login;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ListView;
import android.widget.Spinner;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.ui.extensions.AppAutoCompleteTextView;

/**
 * A field whose menu is as wide as its row and can open with the current choice lying on it.
 *
 * <p>Android's own menu always opens below the field. The width comes from
 * {@code android:dropDownAnchor}, which has to name the row; only the vertical position is worked
 * out here, and only from public API, so there is nothing to keep in step with a library.
 */
public class FieldDropDown extends AppAutoCompleteTextView {
    /** Kept clear of the edges of the screen, in dp. */
    private static final int EDGE_DP = 8;

    /** Height and corners of the row a menu grows out of, in dp. */
    private static final int ROW_DP = 54;
    private static final int CORNER_DP = 20;

    private int menuRowHeight;

    private boolean menuCoversField;

    public FieldDropDown(@NonNull Context context, @Nullable AttributeSet attributes) {
        super(context, attributes);
        this.readAttributes(context, attributes);
    }

    public FieldDropDown(@NonNull Context context, @Nullable AttributeSet attributes, int defStyleAttr) {
        super(context, attributes, defStyleAttr);
        this.readAttributes(context, attributes);
    }

    private void readAttributes(final Context context, final AttributeSet attributes) {
        final TypedArray values = context.obtainStyledAttributes(attributes, R.styleable.FieldDropDown);
        // Grown with the text, or two lines at a large font size are cut off.
        this.menuRowHeight = Math.round(values.getDimensionPixelSize(
                R.styleable.FieldDropDown_menuRowHeight, this.dp(ROW_DP))
                * Math.max(1f, this.getResources().getConfiguration().fontScale));
        this.menuCoversField = values.getBoolean(R.styleable.FieldDropDown_menuCoversField, false);
        values.recycle();

        if (this.menuCoversField) {
            // Nobody types here, so there is no cursor. Left on, Android scrolls to keep the place
            // of one in view, which pushed the end of the text out of the row.
            // Without one it takes no taps either, so those go to the row. It does need the focus
            // while its menu is open: Back and the arrow keys only reach the menu through it.
            this.setMovementMethod(null);
            this.setFocusable(true);
            this.setFocusableInTouchMode(true);
        }
    }

    /** To a screen reader a row is something to choose from, not a box to type in. */
    @Override
    public CharSequence getAccessibilityClassName() {
        return this.menuCoversField ? Spinner.class.getName() : super.getAccessibilityClassName();
    }

    public int getMenuRowHeight() {
        return this.menuRowHeight;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // The label beside the field is part of the same row, so touching it opens the menu too.
        final View row = this.row();
        if (row != null && this.menuCoversField) {
            row.setOnClickListener(v -> this.openOrClose());
        }
    }

    private void openOrClose() {
        if (this.isPopupShowing()) {
            this.dismissDropDown();
            return;
        }
        this.requestFocus();
        this.showDropDown();
    }

    @Override
    public void showDropDown() {
        final boolean opening = !this.isPopupShowing();
        int from = 0;
        final View row = this.row();
        if (this.menuCoversField && row != null && this.getAdapter() != null) {
            final int[] onScreen = new int[2];
            row.getLocationOnScreen(onScreen);
            final Rect visible = new Rect();
            row.getWindowVisibleDisplayFrame(visible);

            final int top = MenuPlacement.top(onScreen[1], row.getHeight(), this.menuRowHeight,
                    this.selectedIndex(), this.getAdapter().getCount(),
                    visible.top + this.dp(EDGE_DP), visible.bottom - this.dp(EDGE_DP));
            // Counted from the bottom of the row, which is where a menu opens by default.
            this.setDropDownVerticalOffset(top - (onScreen[1] + row.getHeight()));
            from = onScreen[1] - top;
        }
        super.showDropDown();

        // With TalkBack or Switch Access on, the library opens a menu of its own and this one
        // stays closed, so there is nothing here to animate.
        if (opening && this.isPopupShowing() && this.getAdapter() instanceof MenuRowAdapter) {
            final View list = ((MenuRowAdapter) this.getAdapter()).getList();
            if (list != null) {
                MenuReveal.open(list, from, this.dp(ROW_DP), this.dp(CORNER_DP));
            }
        }
    }

    /**
     * The first arrow key lands on the current choice, and the ones after it move from there.
     *
     * <p>Opened by touch, Android's list selects nothing, and then it only takes the key if it has
     * something to scroll. With every choice in view it let go of it, so the focus moved to the
     * next row and the menu closed.
     */
    @Override
    public boolean onKeyDown(final int keyCode, final KeyEvent event) {
        final boolean arrow = keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_DPAD_UP;
        if (arrow && this.menuCoversField && this.isPopupShowing()
                && this.getListSelection() == ListView.INVALID_POSITION
                && this.getAdapter() instanceof MenuRowAdapter) {
            final View list = ((MenuRowAdapter) this.getAdapter()).getList();
            if (list != null) {
                list.requestFocusFromTouch();
                this.setListSelection(this.selectedIndex());
                // Or the highlight only shows from the second key on.
                list.refreshDrawableState();
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    /** Taps go to the row, but a keyboard has its focus here, so Enter has to open the menu too. */
    @Override
    public boolean onKeyUp(final int keyCode, final KeyEvent event) {
        final boolean enter = keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER;
        if (enter && this.menuCoversField && !this.isPopupShowing()) {
            this.openOrClose();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    private int selectedIndex() {
        final String current = String.valueOf(this.getText());
        for (int i = 0; i < this.getAdapter().getCount(); i++) {
            if (current.equals(String.valueOf(this.getAdapter().getItem(i)))) {
                return i;
            }
        }
        return 0;
    }

    @Nullable
    private View row() {
        final int anchor = this.getDropDownAnchor();
        return anchor == View.NO_ID ? null : this.getRootView().findViewById(anchor);
    }

    private int dp(final int value) {
        return Math.round(value * this.getResources().getDisplayMetrics().density);
    }
}
