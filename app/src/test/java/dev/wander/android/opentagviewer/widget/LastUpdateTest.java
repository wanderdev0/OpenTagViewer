package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

/** "Updated 14:32" is said about every tag on the widget, so it has to be true of each. */
public class LastUpdateTest {
    private static final Position SOMEWHERE = new Position(1, 48.85, 2.29);

    private static TagOnMap tag(final Position newest, final boolean asked, final Long answeredAt) {
        return new TagOnMap("id", "name", 0, null, newest, List.of(), asked, answeredAt);
    }

    private static TagOnMap answered(final long at) {
        return tag(SOMEWHERE, true, at);
    }

    @Test
    public void itIsTheTimeOfTheTagThatWaitedLongest() {
        assertEquals(100, LastUpdate.of(List.of(answered(300), answered(100), answered(200))));
    }

    @Test
    public void oneAppleNeverAnsweredAboutDoesNotHoldItBackForGood() {
        assertEquals(300, LastUpdate.of(List.of(answered(300), tag(SOMEWHERE, true, null))));
        assertEquals("none answered at all", 0, LastUpdate.of(List.of(tag(SOMEWHERE, true, null))));
    }

    @Test
    public void tagsNobodyAsksAboutDoNotHoldItBack() {
        assertEquals(300, LastUpdate.of(List.of(answered(300), tag(SOMEWHERE, false, null),
                tag(SOMEWHERE, false, 5L))));
    }

    @Test
    public void norDoThoseThatSayThemselvesThatTheyHaveNoPosition() {
        assertEquals(300, LastUpdate.of(List.of(answered(300), tag(null, true, null))));
    }

    @Test
    public void nothingToSpeakFor() {
        assertEquals(0, LastUpdate.of(List.of()));
        assertEquals(0, LastUpdate.of(List.of(tag(SOMEWHERE, false, 5L))));
    }
}
