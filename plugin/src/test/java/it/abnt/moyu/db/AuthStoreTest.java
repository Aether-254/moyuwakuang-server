package it.abnt.moyu.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class AuthStoreTest {
    @TempDir Path temp;

    @Test void newCodeRevokesOldCodeAndEachCodeWorksOnlyOnce() throws Exception {
        try (Db db = new Db(temp.resolve("auth.db"))) {
            AuthStore auth = new AuthStore(db, () -> 1000);
            var who = new AuthStore.Identity("123", "miner");
            String old = auth.issueCode(who, 10000), latest = auth.issueCode(who, 10000);
            assertTrue(auth.consumeCode(old).isEmpty());
            assertEquals(who, auth.consumeCode(latest.toLowerCase(java.util.Locale.ROOT)).orElseThrow());
            assertTrue(auth.consumeCode(latest).isEmpty());
        }
    }

    @Test void sessionLogoutAndExpiryAreEnforcedAtTheExactBoundary() throws Exception {
        AtomicLong clock = new AtomicLong(1000);
        try (Db db = new Db(temp.resolve("auth.db"))) {
            AuthStore auth = new AuthStore(db, clock::get);
            var who = new AuthStore.Identity("123", "miner");
            String code = auth.issueCode(who, 100), session = auth.createSession(who, 100);
            assertEquals(who, auth.session(session).orElseThrow());
            clock.set(1100);
            assertTrue(auth.consumeCode(code).isEmpty());
            assertTrue(auth.session(session).isEmpty());
            session = auth.createSession(who, 100);
            auth.revokeSession(session);
            assertTrue(auth.session(session).isEmpty());
        }
    }
}
