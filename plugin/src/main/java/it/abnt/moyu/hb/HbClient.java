package it.abnt.moyu.hb;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import it.abnt.moyu.Money;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Objects;

/** Backend-only client for destination=balance. Redirects are deliberately not followed. */
public final class HbClient {
    public record Transfer(String id, String outNo, String toUserId, String toUsername, String destination,
                           long cents, String remark, String status, String notSentReason, boolean dryRun, String direction) {
        public boolean matches(String no, String userId, String username, long amount, String memo, boolean dry) {
            return Objects.equals(outNo, no) && Objects.equals(toUserId, userId)
                    && toUsername != null && toUsername.equalsIgnoreCase(username)
                    && "balance".equals(destination) && cents == amount && Objects.equals(remark, memo)
                    && dryRun == dry && "out".equals(direction)
                    && (dry || id != null && !id.isBlank());
        }
    }

    public record Result(int http, String code, String message, Transfer transfer, long retryAfterMs) {
        public boolean ok() { return http == 200 && transfer != null; }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String baseUrl;
    private final String apiKey;
    private final String scope;

    public HbClient(String baseUrl, String apiKey) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        URI uri = URI.create(this.baseUrl);
        boolean loopback = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost()) || "[::1]".equals(uri.getHost());
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || loopback && "http".equals(uri.getScheme())))
            throw new IllegalArgumentException("hb.base-url must be HTTPS (HTTP allowed only for loopback tests)");
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        scope = fingerprint(this.baseUrl + "\n" + this.apiKey);
    }

    public boolean configured() { return apiKey.startsWith("hbk_") && apiKey.length() > 4; }
    public String scope() { return scope; }

    public Result transfer(String outNo, String toUserId, String toUsername, long cents, String remark, boolean dryRun)
            throws IOException, InterruptedException {
        if (cents <= 0 || !outNo.matches("[\\x21-\\x7e]{1,64}") || !toUserId.matches("[1-9][0-9]{0,18}"))
            throw new IllegalArgumentException("invalid transfer identity or amount");
        JsonObject body = new JsonObject();
        body.addProperty("outTransferNo", outNo);
        body.addProperty("toUserId", toUserId);
        body.addProperty("toUsername", toUsername);
        body.addProperty("destination", "balance");
        body.addProperty("amount", Money.format(cents));
        body.addProperty("remark", remark);
        if (dryRun) body.addProperty("dryRun", true);
        return call(HttpRequest.newBuilder(URI.create(baseUrl + "/balance/transfers"))
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .header("Content-Type", "application/json"));
    }

    public Result lookup(String outNo) throws IOException, InterruptedException {
        String enc = java.net.URLEncoder.encode(outNo, StandardCharsets.UTF_8);
        return call(HttpRequest.newBuilder(URI.create(baseUrl + "/balance/transfers/out/" + enc)).GET());
    }

    public JsonObject balance() throws IOException, InterruptedException {
        HttpResponse<String> res = http.send(auth(HttpRequest.newBuilder(URI.create(baseUrl + "/balance")).GET()),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IOException("GET /balance -> HTTP " + res.statusCode());
        return parse(res.body());
    }

    private Result call(HttpRequest.Builder req) throws IOException, InterruptedException {
        HttpResponse<String> res = http.send(auth(req), HttpResponse.BodyHandlers.ofString());
        JsonObject json = parse(res.body());
        long retry = retryAfter(res.headers().firstValue("Retry-After").orElse(null));
        if (res.statusCode() == 200) {
            try {
                JsonObject t = json.getAsJsonObject("transfer"), to = t.getAsJsonObject("to");
                Transfer transfer = new Transfer(str(t, "id"), str(t, "outTransferNo"), str(to, "userId"), str(to, "username"),
                        str(t, "destination"), Money.parse(str(t, "amount")), str(t, "remark"), str(t, "status"),
                        str(t, "notSentReason"), t.has("dryRun") && t.get("dryRun").getAsBoolean(), str(t, "direction"));
                return new Result(200, null, null, transfer, retry);
            } catch (RuntimeException e) {
                return new Result(200, "INVALID_RESPONSE", "Transfer receipt is missing or malformed", null, retry);
            }
        }
        String code = "HTTP_" + res.statusCode(), message = code;
        try {
            if (json.has("error") && json.get("error").isJsonObject()) {
                JsonObject error = json.getAsJsonObject("error");
                if (str(error, "code") != null) code = str(error, "code");
                if (str(error, "message") != null) message = str(error, "message");
            }
        } catch (RuntimeException ignored) { /* Keep the HTTP status for malformed error bodies. */ }
        return new Result(res.statusCode(), safe(code), safe(message), null, retry);
    }

    private String safe(String value) {
        String clean = apiKey.isEmpty() ? value : value.replace(apiKey, "[redacted]");
        clean = clean.replaceAll("[\\r\\n\\t]", " ");
        return clean.substring(0, Math.min(512, clean.length()));
    }

    private HttpRequest auth(HttpRequest.Builder b) {
        if (!configured()) throw new IllegalStateException("HB_API_KEY is not configured");
        return b.header("Authorization", "Bearer " + apiKey).timeout(Duration.ofSeconds(20)).build();
    }

    private static JsonObject parse(String body) {
        try {
            var el = JsonParser.parseString(body);
            return el.isJsonObject() ? el.getAsJsonObject() : new JsonObject();
        } catch (RuntimeException e) { return new JsonObject(); }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    private static String fingerprint(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static long retryAfter(String value) {
        if (value == null) return 0;
        try {
            long ms = value.matches("[0-9]+") ? Math.multiplyExact(Long.parseLong(value), 1000)
                    : Duration.between(java.time.Instant.now(), ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).toMillis();
            return Math.max(0, Math.min(86_400_000L, ms));
        } catch (RuntimeException e) { return 0; }
    }
}
