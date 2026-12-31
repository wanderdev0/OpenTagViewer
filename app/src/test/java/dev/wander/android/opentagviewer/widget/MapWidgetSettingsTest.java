package dev.wander.android.opentagviewer.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import dev.wander.android.opentagviewer.widget.MapWidgetSettings.MapStyle;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.Period;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.Thickness;
import dev.wander.android.opentagviewer.widget.MapWidgetSettings.View;

public class MapWidgetSettingsTest {
    private static final long HOUR = 3_600_000L;

    @Test
    public void whatIsSavedIsWhatIsRead() {
        final MapWidgetSettings settings = MapWidgetSettings.builder()
                .onlyTags(Set.of("one", "two")).period(Period.WEEK).mapStyle(MapStyle.MUTED)
                .view(View.NEWEST_POSITION).thickness(Thickness.THICK).namesOnMap(true)
                .tagList(false).refreshHours(6).build();

        assertEquals(settings, MapWidgetSettings.fromJson(settings.toJson()));
        assertEquals(MapWidgetSettings.defaults(),
                MapWidgetSettings.fromJson(MapWidgetSettings.defaults().toJson()));
    }

    @Test
    public void aNewWidgetShowsEveryTagTodayAndAsksAppleNothingByItself() {
        final MapWidgetSettings defaults = MapWidgetSettings.fromJson(null);

        assertNull(defaults.getOnlyTags());
        assertTrue(defaults.shows("any tag, also one added later"));
        assertEquals(Period.TODAY, defaults.getPeriod());
        assertEquals(MapStyle.SYSTEM, defaults.getMapStyle());
        assertFalse(defaults.refreshesItself());
    }

    /** A widget placed before the choice existed keeps its list. */
    @Test
    public void theTagsAreListedUnlessThatWasTurnedOff() {
        assertTrue(MapWidgetSettings.defaults().isTagList());
        assertTrue(MapWidgetSettings.fromJson("{\"period\":\"WEEK\"}").isTagList());
        assertFalse(MapWidgetSettings.fromJson("{\"tagList\":false}").isTagList());
    }

    @Test
    public void noTagChosenIsNotTheSameAsAllTags() {
        final MapWidgetSettings none = MapWidgetSettings.fromJson(
                MapWidgetSettings.builder().onlyTags(Set.of()).build().toJson());

        assertFalse(none.shows("a tag"));
    }

    @Test
    public void damagedOrUnknownSettingsFallBackWithoutLosingTheRest() {
        assertEquals(MapWidgetSettings.defaults(), MapWidgetSettings.fromJson("{"));

        final MapWidgetSettings read = MapWidgetSettings.fromJson(
                "{\"period\":\"FORTNIGHT\",\"mapStyle\":\"DARK\",\"refreshHours\":0.1}");
        assertEquals(Period.TODAY, read.getPeriod());
        assertEquals(MapStyle.DARK, read.getMapStyle());
        assertEquals(0, read.getRefreshHours());
        assertEquals("an interval that is not offered", 0,
                MapWidgetSettings.fromJson("{\"refreshHours\":2}").getRefreshHours());
    }

    private static long in(final TimeZone zone, final int day, final int hour, final int minute) {
        final Calendar calendar = new GregorianCalendar(zone);
        calendar.clear();
        // The last Sunday of March 2026 is the 29th, when clocks in Berlin go forward.
        calendar.set(2026, Calendar.MARCH, day, hour, minute);
        return calendar.getTimeInMillis();
    }

    @Test
    public void todayStartsAtMidnightHere() {
        final TimeZone berlin = TimeZone.getTimeZone("Europe/Berlin");
        final TimeZone kathmandu = TimeZone.getTimeZone("Asia/Kathmandu");

        assertEquals(in(berlin, 10, 0, 0), Period.TODAY.start(in(berlin, 10, 14, 32), berlin));
        assertEquals(in(berlin, 10, 0, 0), Period.TODAY.start(in(berlin, 10, 0, 0), berlin));
        final long now = in(kathmandu, 10, 3, 0);
        assertEquals(in(kathmandu, 10, 0, 0), Period.TODAY.start(now, kathmandu));
        assertEquals(in(berlin, 9, 0, 0), Period.TODAY.start(now, berlin));
    }

    @Test
    public void theDayTheClocksChangeIsShorter() {
        final TimeZone berlin = TimeZone.getTimeZone("Europe/Berlin");
        final long evening = in(berlin, 29, 20, 0);

        assertEquals(19 * HOUR, evening - Period.TODAY.start(evening, berlin));
    }

    @Test
    public void theOtherPeriodsCountBackFromNow() {
        final long now = 1_800_000_000_000L;
        final TimeZone zone = TimeZone.getTimeZone("UTC");

        assertEquals(now, Period.NEWEST.start(now, zone));
        assertEquals(now - 24 * HOUR, Period.DAY.start(now, zone));
        assertEquals(now - 72 * HOUR, Period.THREE_DAYS.start(now, zone));
        assertEquals(now - 168 * HOUR, Period.WEEK.start(now, zone));
    }

    private static MapWidgetSettings every(final int hours, final Set<String> tags) {
        return MapWidgetSettings.builder().refreshHours(hours).onlyTags(tags).build();
    }

    @Test
    public void theCostShownIsThatOfAllWidgetsAndCountsASharedTagOnce() {
        final List<String> tags = List.of("a", "b", "c", "d");

        assertEquals("a and b hourly, c every three hours, d never", 24 + 24 + 8,
                RequestEstimate.perDay(tags, List.of(every(1, Set.of("a", "b")),
                        every(3, Set.of("b", "c")), every(0, null))));
    }

    @Test
    public void theCostShownIsOneRequestATagEachTime() {
        final List<String> tags = List.of("a", "b", "c", "d");
        assertEquals(0, RequestEstimate.perDay(tags, List.of(every(0, null))));
        assertEquals(96, RequestEstimate.perDay(tags, List.of(every(1, null))));
        assertEquals(8, RequestEstimate.perDay(tags, List.of(every(12, null))));
        assertTrue(RequestEstimate.isMoreThanAllowed(96));
        assertFalse(RequestEstimate.isMoreThanAllowed(70));
    }
}
