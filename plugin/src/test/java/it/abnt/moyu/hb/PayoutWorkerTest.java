package it.abnt.moyu.hb;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import it.abnt.moyu.db.Db;
import it.abnt.moyu.db.Ledger;
import it.abnt.moyu.db.PayoutStore;
import it.abnt.moyu.db.PlayerStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** Real local HTTP transport and SQLite, with no production credentials or external requests. */
class PayoutWorkerTest {
    enum Mode { OK, LOST_ACK, RETRY_BEFORE_SEND, CONFLICT, BAD_RECEIPT, RATE_LIMITED, INVALID_BODY, PERMANENT }
    @TempDir Path temp;
    Db db;
    PayoutStore store;
    PayoutWorker worker;
    HbClient hb;
    HttpServer server;
    String base;
    AtomicLong now = new AtomicLong(1000);
    volatile Mode mode = Mode.OK;
    volatile String corruptField;
    volatile JsonObject remoteReceipt;
    volatile int posts, lookups;
    List<String> bodies = new CopyOnWriteArrayList<>();
    List<String> alerts = new ArrayList<>();

    @BeforeEach void setUp() throws Exception {
        db = new Db(temp.resolve("payout.db"));
        Ledger ledger = new Ledger(db, now::get);
        ledger.init("round1", 5000);
        new PlayerStore(db, now::get).create("123", "miner", 1_800_000);
        ledger.sell("123", new long[]{1000}, 1, r -> new PlayerStore.Body(new byte[0], "spawn", 20, 20, 5, 1000));
        ledger.settle("123", "mc-round1-123");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/open/balance/transfers", this::handle);
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/open";
        hb = new HbClient(base, "hbk_test_key_a");
        store = new PayoutStore(db, now::get);
        worker = new PayoutWorker(store, hb, alerts::add);
    }

    @AfterEach void close() throws Exception {
        if (worker != null) worker.close();
        if (server != null) server.stop(0);
        if (db != null) db.close();
    }

    PayoutStore.Payout order() { return store.forPlayer("123").getFirst(); }

    @Test void successRequiresARealMatchingBalanceReceipt() {
        worker.drain();
        assertEquals("sent", order().status());
        assertEquals(hb.scope(), order().apiScope());
        assertEquals(1000, store.sentTotal());
        worker.drain();
        assertEquals(1, posts);
        JsonObject request = JsonParser.parseString(bodies.getFirst()).getAsJsonObject();
        assertEquals("balance", request.get("destination").getAsString());
        assertEquals("10.00", request.get("amount").getAsString());
        assertFalse(request.has("dryRun"));
    }

    @Test void dryRunValidatesWithTheApiButNeverCountsAsSent() throws Exception {
        worker.close();
        worker = new PayoutWorker(store, hb, alerts::add, true);
        worker.drain();
        assertEquals("dry_run", order().status());
        assertEquals(0, store.sentTotal());
        assertEquals(1, posts);
        assertEquals(0, lookups);
        JsonObject request = JsonParser.parseString(bodies.getFirst()).getAsJsonObject();
        assertTrue(request.get("dryRun").getAsBoolean());
        worker.drain();
        assertEquals(1, posts, "a dry-run order is finished, not retried");
    }
    @Test void acceptedTransferWithLostAckIsLookedUpAfterRestartWithoutSendingAgain() throws Exception {
        mode = Mode.LOST_ACK;
        worker.drain();
        assertEquals("pending", order().status());
        assertNotNull(order().apiScope());
        worker.close();
        db.close();
        db = new Db(temp.resolve("payout.db"));
        store = new PayoutStore(db, now::get);
        worker = new PayoutWorker(store, new HbClient(base, "hbk_test_key_a"), alerts::add);
        now.addAndGet(600_000);
        worker.drain();
        assertEquals("sent", order().status());
        assertEquals(1, posts);
        assertEquals(1, lookups);
        assertEquals(2, order().attempts());
    }

    @Test void absentRemoteOrderIsRetriedWithIdenticalStoredBody() {
        mode = Mode.RETRY_BEFORE_SEND;
        worker.drain();
        now.addAndGet(600_000);
        worker.drain();
        assertEquals("sent", order().status());
        assertEquals(2, posts);
        assertEquals(1, lookups);
        assertEquals(bodies.get(0), bodies.get(1));
    }

    @ParameterizedTest @ValueSource(strings = {"key", "endpoint"})
    void changingTheIdempotencyScopeBlocksAllFurtherRequests(String change) {
        mode = Mode.LOST_ACK;
        worker.drain();
        worker.close();
        HbClient changed = new HbClient(change.equals("endpoint") ? base + "/v2" : base,
                change.equals("key") ? "hbk_test_key_b" : "hbk_test_key_a");
        worker = new PayoutWorker(store, changed, alerts::add);
        now.addAndGet(600_000);
        worker.drain();
        assertEquals("blocked", order().status());
        assertEquals(1, posts);
        assertEquals(0, lookups);
        assertEquals(0, store.requeueFailed(changed.scope()));
        assertFalse(order().apiScope().contains("hbk_"));
        assertEquals(1, store.requeueFailed(hb.scope()));
        worker.close();
        worker = new PayoutWorker(store, hb, alerts::add);
        worker.drain();
        assertEquals("sent", order().status());
        assertEquals(1, posts);
    }

    @Test void conflictCannotBeMarkedPaidJustBecauseAnotherOrderWasSent() {
        mode = Mode.CONFLICT;
        worker.drain();
        assertEquals("blocked", order().status());
        assertEquals(0, store.sentTotal());
        assertEquals(1, lookups);
    }

    @ParameterizedTest @ValueSource(strings = {"recipient", "username", "amount", "outTransferNo", "destination", "remark", "dryRun", "direction", "id", "status"})
    void mismatchedReceiptsNeverMarkTheOrderPaid(String field) {
        mode = Mode.BAD_RECEIPT;
        corruptField = field;
        worker.drain();
        assertEquals("blocked", order().status());
        assertEquals(0, store.sentTotal());
    }

    @Test void retryAfterIsRespectedEvenWhenLongerThanTheLocalBackoff() {
        mode = Mode.RATE_LIMITED;
        worker.drain();
        now.addAndGet(3_599_999);
        assertTrue(store.due(20).isEmpty());
        now.incrementAndGet();
        assertEquals(1, store.due(20).size());
        assertEquals(3_600_000, HbClient.retryAfter("3600"));
    }

    @Test void rateLimitPausesTheWholeKeyRatherThanTryingEveryPendingOrder() {
        Ledger ledger = new Ledger(db, now::get);
        new PlayerStore(db, now::get).create("456", "second", 1_800_000);
        ledger.sell("456", new long[]{100}, 1, r -> new PlayerStore.Body(new byte[0], "spawn", 20, 20, 5, 1000));
        ledger.settle("456", "mc-round1-456");
        mode = Mode.RATE_LIMITED;
        worker.drain();
        worker.drain();
        assertEquals(1, posts);
        assertEquals(1, store.due(20).size());
    }

    @Test void malformedSuccessIsNotPaymentAndPermanentErrorsNeedOriginalKeyToRetry() {
        mode = Mode.INVALID_BODY;
        worker.drain();
        assertEquals("pending", order().status());
        assertEquals(0, store.sentTotal());
        mode = Mode.PERMANENT;
        now.addAndGet(600_000);
        worker.drain();
        assertEquals("failed", order().status());
        assertEquals(0, store.requeueFailed("different-scope"));
        assertEquals(1, store.requeueFailed(hb.scope()));
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            if (ex.getRequestMethod().equals("GET")) {
                lookups++;
                if (remoteReceipt == null) error(ex, 404, "TRANSFER_NOT_FOUND");
                else reply(ex, 200, remoteReceipt.toString());
                return;
            }
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            bodies.add(body);
            posts++;
            JsonObject request = JsonParser.parseString(body).getAsJsonObject();
            switch (mode) {
                case RATE_LIMITED -> {
                    ex.getResponseHeaders().set("Retry-After", "3600");
                    error(ex, 429, "RATE_LIMITED");
                }
                case INVALID_BODY -> reply(ex, 200, "{}");
                case PERMANENT -> error(ex, 404, "RECIPIENT_NOT_FOUND");
                case LOST_ACK -> {
                    remoteReceipt = receipt(request);
                    error(ex, 502, "UPSTREAM_RESPONSE_LOST");
                }
                case RETRY_BEFORE_SEND -> {
                    if (posts == 1) error(ex, 503, "UNAVAILABLE");
                    else { remoteReceipt = receipt(request); reply(ex, 200, remoteReceipt.toString()); }
                }
                case CONFLICT -> {
                    remoteReceipt = receipt(request);
                    remoteReceipt.getAsJsonObject("transfer").addProperty("amount", "0.01");
                    error(ex, 409, "OUT_TRANSFER_NO_CONFLICT");
                }
                case BAD_RECEIPT -> {
                    remoteReceipt = receipt(request);
                    JsonObject t = remoteReceipt.getAsJsonObject("transfer");
                    switch (corruptField) {
                        case "recipient" -> t.getAsJsonObject("to").addProperty("userId", "999");
                        case "username" -> t.getAsJsonObject("to").addProperty("username", "someone-else");
                        case "amount" -> t.addProperty("amount", "0.01");
                        case "dryRun" -> t.addProperty("dryRun", true);
                        case "id" -> t.add("id", com.google.gson.JsonNull.INSTANCE);
                        default -> t.addProperty(corruptField, "wrong");
                    }
                    reply(ex, 200, remoteReceipt.toString());
                }
                case OK -> {
                    remoteReceipt = receipt(request);
                    reply(ex, 200, remoteReceipt.toString());
                }
            }
        } finally { ex.close(); }
    }

    private static JsonObject receipt(JsonObject request) {
        JsonObject t = new JsonObject(), to = new JsonObject(), envelope = new JsonObject();
        t.addProperty("id", "hb-test-1");
        for (String key : List.of("outTransferNo", "destination", "amount", "remark")) t.add(key, request.get(key));
        t.addProperty("status", "sent");
        t.addProperty("direction", "out");
        if (request.has("dryRun") && request.get("dryRun").getAsBoolean()) {
            // Like the real API: a dry run has no platform id and says so.
            t.add("id", com.google.gson.JsonNull.INSTANCE);
            t.addProperty("dryRun", true);
        }
        to.add("userId", request.get("toUserId"));
        to.add("username", request.get("toUsername"));
        t.add("to", to);
        envelope.add("transfer", t);
        return envelope;
    }

    private static void error(HttpExchange ex, int status, String code) throws IOException {
        JsonObject error = new JsonObject(), envelope = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", "test response");
        envelope.add("error", error);
        reply(ex, status, envelope.toString());
    }

    private static void reply(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }
}
