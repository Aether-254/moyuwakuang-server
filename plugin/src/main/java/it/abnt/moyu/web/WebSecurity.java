package it.abnt.moyu.web;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class WebSecurity {
    private WebSecurity() {}

    static boolean sameOrigin(String configured, String origin) {
        if (origin == null) return true; // Forms still need their session-bound CSRF token.
        try {
            URI expected = URI.create(configured), actual = URI.create(origin);
            return actual.getHost() != null && actual.getUserInfo() == null && actual.getQuery() == null && actual.getFragment() == null
                    && (actual.getPath() == null || actual.getPath().isEmpty())
                    && expected.getScheme().equalsIgnoreCase(actual.getScheme())
                    && expected.getHost().equalsIgnoreCase(actual.getHost()) && port(expected) == port(actual);
        } catch (RuntimeException e) { return false; }
    }

    private static int port(URI u) { return u.getPort() >= 0 ? u.getPort() : "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80; }

    static String csrf(String session) {
        if (session == null || !session.matches("[a-f0-9]{64}")) return "";
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(("moyu-form:" + session).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static boolean validCsrf(String session, String submitted) {
        String expected = csrf(session);
        return !expected.isEmpty() && submitted != null
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), submitted.getBytes(StandardCharsets.UTF_8));
    }
}
