package dev.wander.android.opentagviewer.ui.login;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;
import java.util.Map;

public class MenuRowMatchingTest {
    private static final List<String> SERVERS =
            List.of("https://ani.sidestore.io", "https://ani.sidestore.app", "https://ani.example.com");
    private static final Map<String, String> NAMES = Map.of("https://ani.example.com", "Macley");

    @Test
    public void aFieldHoldingAChoiceStillOffersAllOfThem() {
        assertEquals(SERVERS, MenuRowAdapter.matching(SERVERS, NAMES, "https://ani.sidestore.io"));
        assertEquals(SERVERS, MenuRowAdapter.matching(SERVERS, NAMES, ""));
        assertEquals(SERVERS, MenuRowAdapter.matching(SERVERS, NAMES, null));
    }

    @Test
    public void typingNarrowsByAddressAndByName() {
        assertEquals(List.of("https://ani.sidestore.app"),
                MenuRowAdapter.matching(SERVERS, NAMES, "store.app"));
        assertEquals(List.of("https://ani.example.com"),
                MenuRowAdapter.matching(SERVERS, NAMES, "macl"));
    }
}
