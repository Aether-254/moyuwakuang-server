package it.abnt.moyu.db;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import static org.junit.jupiter.api.Assertions.*;

class LedgerTest {
    @TempDir Path temp;
    Db db;
    Ledger ledger;
    PlayerStore players;
    PayoutStore payouts;

    static PlayerStore.Body body(String inventory) {
        return new PlayerStore.Body(inventory == null ? null : inventory.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "world;0;64;0;0;0", 20, 20, 5, 1_700_000);
    }

    @BeforeEach void open() throws Exception {
        db = new Db(temp.resolve("game.db"));
        ledger = new Ledger(db, () -> 1000);
        ledger.init("round1", 5000);
        players = new PlayerStore(db, () -> 1000);
        payouts = new PayoutStore(db, () -> 1000);
        players.create("1", "miner", 1_800_000);
        players.create("2", "picker", 1_800_000);
    }

    @AfterEach void close() throws Exception { db.close(); }
    void sell(String id, long... prices) {
        ledger.sell(id, prices, 1, result -> body("sold"));
        assertTrue(ledger.audit().ok());
    }

    @Test void consoleSaleIsExactAndBulkPurchaseCountsEveryItem() {
        assertFalse(ledger.sellExact("1", 5001, 1, body("after")));
        assertEquals(0, ledger.balance("1"));
        assertEquals(5000, ledger.pool());
        assertTrue(ledger.sellExact("1", 500, 1, body("after")));
        assertEquals(Ledger.PurchaseResult.LIMIT_REACHED, ledger.buy("1", 200, "totem", 1, 2, body("two")));
        assertEquals(500, ledger.balance("1"));
        assertEquals(Ledger.PurchaseResult.BOUGHT, ledger.buy("1", 200, "bread", 3, 2, body("two")));
        assertEquals(Ledger.PurchaseResult.LIMIT_REACHED, ledger.buy("1", 200, "bread", 3, 2, body("four")));
        assertEquals(300, ledger.balance("1"));
        assertTrue(ledger.audit().ok());
    }

    @Test void sellUpgradeDeathPickupAndSettlementConserveTheFiftyFishPool() {
        sell("1", 1000);
        assertEquals(Ledger.PurchaseResult.BOUGHT, ledger.buy("1", 100, "iron", 0, body("upgraded")));
        var coin = ledger.dropOnDeath("1", 15, "world", 0, 64, 0, body(null)).orElseThrow();
        assertEquals(135, coin.cents()); // 15% of the spendable 9.00, not the 10.00 sale.
        assertEquals(765, ledger.balance("1"));
        assertNull(players.get("1").orElseThrow().inventory());
        assertEquals(135, ledger.pickupCoin(coin.id(), "2"));
        assertEquals(0, ledger.pickupCoin(coin.id(), "1"));
        assertEquals(765, ledger.settle("1", "mc-round1-1"));
        assertEquals(-1, ledger.settle("1", "mc-round1-1"));
        assertEquals(135, ledger.settle("2", "mc-round1-2"));
        assertEquals(new Ledger.Audit(5000, 4100, 0, 0, 900), ledger.audit());
        assertEquals(2, payouts.due(20).size());
        assertEquals(0, payouts.sentTotal());
    }

    @Test void inventoryFailureRollsBackSaleAndMarketClosure() {
        players.saveBody("1", body("ore"));
        assertThrows(IllegalStateException.class, () -> ledger.sell("1", new long[]{5000}, 1, result -> {
            throw new IllegalStateException("serialization failed");
        }));
        assertEquals(5000, ledger.pool());
        assertEquals(0, ledger.balance("1"));
        assertFalse(ledger.marketClosed());
        assertArrayEquals(body("ore").inventory(), players.get("1").orElseThrow().inventory());
        assertTrue(ledger.audit().ok());
    }

    @Test void partialSaleNeverOverdrawsAndOnlyRemovesPaidOre() {
        sell("2", 4900);
        var sale = ledger.sell("1", new long[]{200, 60, 50, 40}, 1, result -> body("200,50"));
        assertArrayEquals(new boolean[]{false, true, false, true}, sale.sold());
        assertEquals(100, sale.cents());
        assertTrue(sale.marketClosedNow());
        assertEquals(0, ledger.pool());
        assertTrue(ledger.audit().ok());
    }

    @Test void purchaseLimitsBelongToEachItemAndFailedPurchasesDoNotConsumeTheLimit() {
        assertEquals(Ledger.PurchaseResult.INSUFFICIENT, ledger.buy("1", 250, "totem", 1, body("totem")));
        sell("1", 500);
        assertEquals(Ledger.PurchaseResult.BOUGHT, ledger.buy("1", 250, "totem", 1, body("totem")));
        assertEquals(Ledger.PurchaseResult.LIMIT_REACHED, ledger.buy("1", 250, "totem", 1, body("two")));
        assertEquals(Ledger.PurchaseResult.BOUGHT, ledger.buy("1", 100, "shield", 1, body("shield")));
        assertEquals(150, ledger.balance("1"));
        assertTrue(ledger.audit().ok());
    }

    @Test void concurrentCoinPickupCreditsExactlyOnePlayer() throws Exception {
        sell("1", 1000);
        var coin = ledger.dropOnDeath("1", 15, "world", 0, 64, 0, body(null)).orElseThrow();
        try (var exec = Executors.newFixedThreadPool(2)) {
            var results = exec.invokeAll(List.<Callable<Long>>of(
                    () -> ledger.pickupCoin(coin.id(), "1"), () -> ledger.pickupCoin(coin.id(), "2")));
            assertEquals(150, results.get(0).get() + results.get(1).get());
        }
        assertTrue(ledger.audit().ok());
    }

    @Test void persistedOrderSurvivesReopeningWithoutResettingThePool() throws Exception {
        sell("1", 1000);
        ledger.settle("1", "mc-round1-1");
        db.close();
        db = new Db(temp.resolve("game.db"));
        ledger = new Ledger(db, () -> 2000);
        ledger.init("round1", 99999);
        assertEquals(5000, ledger.audit().total());
        assertEquals(1000, new PayoutStore(db, () -> 2000).due(20).getFirst().cents());
        assertThrows(IllegalStateException.class, () -> ledger.init("round2", 5000));
        assertTrue(ledger.audit().ok());
    }

    @Test void emptySettlementCreatesNoApiTransferAndEndReturnsGroundMoney() {
        assertEquals(0, ledger.settle("2", "mc-round1-2"));
        assertTrue(payouts.due(20).isEmpty());
        sell("1", 1000);
        ledger.dropOnDeath("1", 15, "world", 0, 64, 0, body(null));
        ledger.settle("1", "mc-round1-1");
        assertEquals(150, ledger.endEvent());
        assertEquals(0, ledger.endEvent());
        assertTrue(ledger.ended());
        assertTrue(ledger.audit().ok());
    }
}
