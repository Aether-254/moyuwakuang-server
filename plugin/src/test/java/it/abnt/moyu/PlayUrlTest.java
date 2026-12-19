package it.abnt.moyu;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PlayUrlTest {
    private static final String CLIENT = "https://client.example.com/WASM/";

    @Test void encodesServerAddress() {
        assertEquals(CLIENT + "?server=wss%3A%2F%2Fmine.example.com%2Fws", GameConfig.playUrl(CLIENT, "wss://mine.example.com/ws"));
    }

    @Test void emptyServerDisablesLink() {
        assertEquals("", GameConfig.playUrl(CLIENT, ""));
        assertEquals("", GameConfig.playUrl("", null));
    }

    @Test void rejectsWrongAddresses() {
        for (String bad : new String[]{"mine.example.com", "https://mine.example.com", "javascript:alert(1)"})
            assertThrows(IllegalArgumentException.class, () -> GameConfig.playUrl(CLIENT, bad), bad);
        for (String bad : new String[]{"", "javascript:alert(1)", CLIENT + "?server=x"})
            assertThrows(IllegalArgumentException.class, () -> GameConfig.playUrl(bad, "wss://mine.example.com/ws"), bad);
    }
}
