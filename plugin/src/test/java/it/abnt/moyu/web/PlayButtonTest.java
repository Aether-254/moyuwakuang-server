package it.abnt.moyu.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayButtonTest {
    @Test void shownOnlyWhenConfigured() {
        assertEquals("", WebServer.playButton(""));
        assertTrue(WebServer.playButton("https://client.example.com/").contains("href=\"/play\""));
    }
}
