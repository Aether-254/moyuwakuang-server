package it.abnt.moyu.fishshop;

import java.nio.file.Path;
import java.sql.*;

/** Editor-only money. This database has no payout table or network client. */
public final class TestLedger implements AutoCloseable {
    public record Pending(byte[] before, byte[] after) {}
    private final Connection db;
    public TestLedger(Path path) throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
        try (var s = db.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA synchronous=FULL");
            s.execute("CREATE TABLE IF NOT EXISTS balances(id TEXT PRIMARY KEY, cents INTEGER NOT NULL CHECK(cents>=0))");
            s.execute("CREATE TABLE IF NOT EXISTS purchases(id TEXT, item TEXT, count INTEGER NOT NULL, PRIMARY KEY(id,item))");
            s.execute("CREATE TABLE IF NOT EXISTS pending(id TEXT PRIMARY KEY, before_inv BLOB NOT NULL, after_inv BLOB NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS audit(seq INTEGER PRIMARY KEY, ts INTEGER, id TEXT, action TEXT, delta INTEGER, balance INTEGER)");
        }
    }
    public long balance(String id) throws SQLException {
        try (var q = db.prepareStatement("SELECT cents FROM balances WHERE id=?")) {
            q.setString(1, id);
            try (var r = q.executeQuery()) { return r.next() ? r.getLong(1) : 0; }
        }
    }
    public Pending pending(String id) throws SQLException {
        try (var q = db.prepareStatement("SELECT before_inv,after_inv FROM pending WHERE id=?")) {
            q.setString(1, id);
            try (var r = q.executeQuery()) { return r.next() ? new Pending(r.getBytes(1), r.getBytes(2)) : null; }
        }
    }
    public void finish(String id) throws SQLException {
        try (var q = db.prepareStatement("DELETE FROM pending WHERE id=?")) { q.setString(1, id); q.executeUpdate(); }
    }
    public void set(String id, long cents) throws SQLException {
        if (cents < 0) throw new IllegalArgumentException("测试余额不能为负");
        transaction(() -> {
            if (pending(id) != null) throw new IllegalStateException("有待恢复交易，暂不能修改余额");
            long delta = Math.subtractExact(cents, balance(id));
            writeBalance(id, cents);
            audit(id, "set", delta, cents);
        });
    }
    public void reset(String id) throws SQLException {
        transaction(() -> {
            if (pending(id) != null) throw new IllegalStateException("有待恢复交易，暂不能重置");
            long old = balance(id);
            writeBalance(id, 0);
            try (var q = db.prepareStatement("DELETE FROM purchases WHERE id=?")) { q.setString(1, id); q.executeUpdate(); }
            audit(id, "reset", -old, 0);
        });
    }
    public long trade(String id, String key, int amount, int limit, long delta, byte[] before, byte[] after) throws SQLException {
        if (amount < 1 || limit < 0 || delta == 0 || before == null || after == null) throw new IllegalArgumentException("无效交易");
        transaction(() -> {
            if (pending(id) != null) throw new IllegalStateException("上笔交易尚未恢复");
            long next = Math.addExact(balance(id), delta);
            if (next < 0) throw new IllegalArgumentException("余额不足");
            if (delta < 0) {
                long bought = 0;
                try (var q = db.prepareStatement("SELECT count FROM purchases WHERE id=? AND item=?")) {
                    q.setString(1, id); q.setString(2, key);
                    try (var r = q.executeQuery()) { if (r.next()) bought = r.getLong(1); }
                }
                if (limit > 0 && Math.addExact(bought, amount) > limit) throw new IllegalArgumentException("超过该商品的限购数量");
                try (var q = db.prepareStatement("INSERT INTO purchases VALUES(?,?,?) ON CONFLICT(id,item) DO UPDATE SET count=excluded.count")) {
                    q.setString(1, id); q.setString(2, key); q.setLong(3, Math.addExact(bought, amount)); q.executeUpdate();
                }
            }
            writeBalance(id, next);
            try (var q = db.prepareStatement("INSERT INTO pending VALUES(?,?,?)")) {
                q.setString(1, id); q.setBytes(2, before); q.setBytes(3, after); q.executeUpdate();
            }
            audit(id, (delta > 0 ? "sell:" : "shop:") + key + ":" + amount, delta, next);
        });
        return balance(id);
    }
    private void writeBalance(String id, long cents) throws SQLException {
        try (var q = db.prepareStatement("INSERT INTO balances VALUES(?,?) ON CONFLICT(id) DO UPDATE SET cents=excluded.cents")) {
            q.setString(1, id); q.setLong(2, cents); q.executeUpdate();
        }
    }
    private void audit(String id, String action, long delta, long balance) throws SQLException {
        try (var q = db.prepareStatement("INSERT INTO audit(ts,id,action,delta,balance) VALUES(?,?,?,?,?)")) {
            q.setLong(1, System.currentTimeMillis()); q.setString(2, id); q.setString(3, action);
            q.setLong(4, delta); q.setLong(5, balance); q.executeUpdate();
        }
    }
    private interface Work { void run() throws SQLException; }
    private void transaction(Work work) throws SQLException {
        db.setAutoCommit(false);
        try { work.run(); db.commit(); }
        catch (Exception e) { db.rollback(); throw e; }
        finally { db.setAutoCommit(true); }
    }
    @Override public void close() throws SQLException { db.close(); }
}
