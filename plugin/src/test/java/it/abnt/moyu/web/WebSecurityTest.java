package it.abnt.moyu.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class WebSecurityTest {
    @ParameterizedTest @ValueSource(strings = {
            "https://mine.example", "https://mine.example.com.evil.test", "https://mine.example.com:444",
            "http://mine.example.com", "null", "https://evil@mine.example.com", "https://mine.example.com/evil"
    })
    void originPrefixesAndOtherOriginsCannotIssueCodes(String origin) {
        assertFalse(WebSecurity.sameOrigin("https://mine.example.com", origin));
    }

    @Test void exactOriginAndExplicitDefaultPortMatch() {
        assertTrue(WebSecurity.sameOrigin("https://mine.example.com", "https://mine.example.com"));
        assertTrue(WebSecurity.sameOrigin("https://mine.example.com", "https://mine.example.com:443"));
    }

    @Test void formsRequireATokenBoundToTheCurrentSession() {
        String a = "a".repeat(64), b = "b".repeat(64);
        assertTrue(WebSecurity.validCsrf(a, WebSecurity.csrf(a)));
        assertFalse(WebSecurity.validCsrf(b, WebSecurity.csrf(a)));
        assertFalse(WebSecurity.validCsrf(a, null));
        assertFalse(WebSecurity.validCsrf(null, ""));
        assertNotEquals(a, WebSecurity.csrf(a));
    }
}
