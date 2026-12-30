package dev.wander.android.opentagviewer.ui.settings;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.text.Spanned;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import dev.wander.android.opentagviewer.R;
import dev.wander.android.opentagviewer.Shot;
import dev.wander.android.opentagviewer.ui.TestHostActivity;

/** iOS Maps in the list of maps: greyed out on a phone that cannot show it, explained on one that can. */
@RunWith(AndroidJUnit4.class)
public class ChoosingIosMapsTest {
    private static final String REASON = "Needs Android System WebView";

    @Test
    public void aMapThePhoneCannotShowIsGreyedOutWithTheReason() {
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            for (final int row : new int[]{MapProviderAdapter.DROPDOWN_ROW, MapProviderAdapter.DIALOG_ROW}) {
                scenario.onActivity(activity -> {
                    final MapProviderAdapter maps = new MapProviderAdapter(activity, row,
                            List.of("OpenStreetMap", "iOS Maps"), Map.of("iOS Maps", REASON));
                    final FrameLayout list = new FrameLayout(activity);

                    final TextView greyed = (TextView) maps.getView(1, null, list);
                    assertFalse(maps.isEnabled(1));
                    assertFalse(greyed.isEnabled());
                    assertEquals("iOS Maps\n" + REASON, greyed.getText().toString());

                    // Rows are reused as a list scrolls, and must not stay grey.
                    final TextView reused = (TextView) maps.getView(0, greyed, list);
                    assertTrue(maps.isEnabled(0));
                    assertTrue(reused.isEnabled());
                    assertFalse(reused.getText() instanceof Spanned);
                    assertEquals("OpenStreetMap", reused.getText().toString());
                });
            }
            scenario.onActivity(activity -> new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.map_provider)
                    .setSingleChoiceItems(new MapProviderAdapter(activity, MapProviderAdapter.DIALOG_ROW,
                            List.of("OpenStreetMap", "iOS Maps"), Map.of("iOS Maps", REASON)), 0, null)
                    .show());
            final View[] shown = {null};
            onView(withText("iOS Maps\n" + REASON)).inRoot(isDialog()).check(matches(isDisplayed()))
                    .check((view, missing) -> shown[0] = view);
            Shot.ofTheWindowOf(shown[0], "ios-maps-greyed-out");
        }
    }

    @Test
    public void choosingItSaysWhatItDependsOnFirst() {
        try (ActivityScenario<TestHostActivity> scenario = ActivityScenario.launch(TestHostActivity.class)) {
            final AtomicReference<String> answer = new AtomicReference<>();

            scenario.onActivity(activity -> this.ask(activity, answer));
            final View[] shown = {null};
            onView(withText(R.string.map_provider_apple_web_about)).inRoot(isDialog())
                    .check(matches(isDisplayed()))
                    .check((view, missing) -> shown[0] = view);
            Shot.ofTheWindowOf(shown[0], "ios-maps-about");
            onView(withText(R.string.map_provider_apple_web_use)).inRoot(isDialog()).perform(click());
            assertEquals("use", answer.get());

            scenario.onActivity(activity -> this.ask(activity, answer));
            onView(withText(R.string.cancel)).inRoot(isDialog()).perform(click());
            assertEquals("cancel", answer.get());
        }
    }

    private void ask(final TestHostActivity activity, final AtomicReference<String> answer) {
        AppleWebMapDialog.show(activity, () -> answer.set("use"), () -> answer.set("cancel"));
    }
}
