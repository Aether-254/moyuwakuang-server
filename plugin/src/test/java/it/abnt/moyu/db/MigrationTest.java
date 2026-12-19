package it.abnt.moyu.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.sql.DriverManager;
import static org.junit.jupiter.api.Assertions.*;

class MigrationTest {
    @TempDir Path temp;

    @Test void legacyUnsentOrdersWithUnknownKeysAreQuarantinedEvenWithZeroAttempts() throws Exception {
        Path file = temp.resolve("legacy.db");
        Class.forName("org.sqlite.JDBC");
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + file); var s = c.createStatement()) {
            s.execute("CREATE TABLE payouts(out_no TEXT PRIMARY KEY,ld_id TEXT,username TEXT,cents INTEGER,status TEXT,"
                    + "attempts INTEGER DEFAULT 0,next_at INTEGER DEFAULT 0,last_error TEXT,hb_id TEXT,created_at INTEGER,updated_at INTEGER)");
            s.execute("INSERT INTO payouts(out_no,ld_id,username,cents,status,created_at,updated_at) VALUES ('old','123','miner',100,'pending',0,0)");
        }
        try (Db db = new Db(file)) {
            PayoutStore store = new PayoutStore(db, () -> 1000);
            assertTrue(store.due(20).isEmpty());
            assertEquals("legacy-unknown", store.byStatus("blocked").getFirst().apiScope());
            assertEquals(0, store.requeueFailed("some-key"));
        }
        try (Db db = new Db(file)) {
            assertEquals(1, new PayoutStore(db, () -> 1000).byStatus("blocked").size());
        }
    }
}
