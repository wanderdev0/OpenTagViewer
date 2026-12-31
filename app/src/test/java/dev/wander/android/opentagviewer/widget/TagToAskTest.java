package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import dev.wander.android.opentagviewer.python.AccessoryRequest;

/** When not every tag fits into a run, those that waited longest go first. */
public class TagToAskTest {

    private static TagToAsk tag(final String id, final Long lastChecked) {
        return new TagToAsk(new AccessoryRequest(id, "{}"), lastChecked, false);
    }

    @Test
    public void neverCheckedThenOldestFirst() {
        final List<TagToAsk> tags = new ArrayList<>(List.of(
                tag("new", 900L), tag("never", null), tag("old", 100L), tag("middle", 500L)));
        tags.sort(TagToAsk.OLDEST_CHECKED_FIRST);

        assertEquals(List.of("never", "old", "middle", "new"), tags.stream()
                .map(each -> each.getRequest().getBeaconId()).collect(Collectors.toList()));
    }
}
