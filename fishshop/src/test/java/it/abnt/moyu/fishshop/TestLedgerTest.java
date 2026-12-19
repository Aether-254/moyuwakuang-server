package it.abnt.moyu.fishshop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class TestLedgerTest {
    @TempDir Path temp;
    @Test void tradeAndPendingInventorySurviveRestartWithoutDoubleCredit() throws Exception {
        Path path = temp.resolve("test.db");
        try (var db = new TestLedger(path)) {
            assertEquals(60, db.trade("player", "coal", 6, 0, 60, new byte[]{1}, new byte[]{2}));
            assertThrows(IllegalStateException.class, () -> db.trade("player", "coal", 6, 0, 60, new byte[]{1}, new byte[]{2}));
        }
        try (var db = new TestLedger(path)) {
            assertEquals(60, db.balance("player"));
            assertArrayEquals(new byte[]{2}, db.pending("player").after());
            db.finish("player");
            assertNull(db.pending("player"));
            assertEquals(10, db.trade("player", "bread", 1, 0, -50, new byte[]{2}, new byte[]{3}));
        }
    }
    @Test void insufficientBalanceAndBulkLimitLeaveNoPartialTransaction() throws Exception {
        try (var db = new TestLedger(temp.resolve("test.db"))) {
            db.set("p", 500);
            assertThrows(IllegalArgumentException.class, () -> db.trade("p", "totem", 2, 1, -400, new byte[]{1}, new byte[]{2}));
            assertThrows(IllegalArgumentException.class, () -> db.trade("p", "totem", 1, 1, -600, new byte[]{1}, new byte[]{2}));
            assertEquals(500, db.balance("p"));
            assertNull(db.pending("p"));
            assertEquals(300, db.trade("p", "totem", 1, 1, -200, new byte[]{1}, new byte[]{2}));
            db.finish("p");
            assertThrows(IllegalArgumentException.class, () -> db.trade("p", "totem", 1, 1, -200, new byte[]{2}, new byte[]{3}));
            assertEquals(300, db.balance("p"));
        }
    }
    @Test void overflowAndNegativeBalanceCannotCorruptLedger() throws Exception {
        try (var db = new TestLedger(temp.resolve("test.db"))) {
            db.set("p", Long.MAX_VALUE);
            assertThrows(ArithmeticException.class, () -> db.trade("p", "coal", 1, 0, 1, new byte[]{1}, new byte[]{2}));
            assertEquals(Long.MAX_VALUE, db.balance("p"));
            assertNull(db.pending("p"));
            assertThrows(IllegalArgumentException.class, () -> db.set("p", -1));
        }
    }
    @Test void moneyRejectsRoundingExponentsAndOverflow() {
        assertEquals(1, FishMoney.parse("0.01"));
        assertEquals(1000, FishMoney.parse("10"));
        for (String invalid : new String[]{"-1", "1.001", "NaN", "1e2", "01", " 1", ".1"})
            assertThrows(IllegalArgumentException.class, () -> FishMoney.parse(invalid));
        assertThrows(ArithmeticException.class, () -> FishMoney.parse("99999999999999999999"));
    }
}
