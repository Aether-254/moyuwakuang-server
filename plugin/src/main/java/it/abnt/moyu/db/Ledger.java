package it.abnt.moyu.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * The money book. Invariant, checked by {@link #audit()}:
 *
 * <pre>pool + Σ player balances + Σ ground coins + Σ payouts == total</pre>
 *
 * Selling moves money pool → balance (reserved at sale time). Spending moves balance → pool.
 * Death moves a share of balance → ground coin; picking it up moves ground → balance.
 * Settling moves balance → payout row, which the payout worker sends to the red-envelope site.
 */
public final class Ledger {
    public record Coin(long id, long cents, String world, double x, double y, double z) {}

    public record Audit(long total, long pool, long balances, long ground, long payouts) {
        public boolean ok() {
            return pool + balances + ground + payouts == total;
        }
    }

    public record SaleResult(boolean[] sold, long cents, boolean marketClosedNow) {}
    public enum PurchaseResult { BOUGHT, INSUFFICIENT, LIMIT_REACHED }

    private final Db db;
    private final Clock clock;

    public interface Clock {
        long now();
    }

    public Ledger(Db db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    /** Sets the pool on first start only. Changing the config later never changes an existing pool. */
    public void init(String eventId, long totalCents) {
        if (eventId == null || !eventId.matches("[A-Za-z0-9_-]{1,24}") || totalCents <= 0)
            throw new IllegalArgumentException("invalid event ID or pool");
        db.tx(c -> {
            String existing = meta(c, "event_id");
            if (existing != null && !existing.equals(eventId))
                throw new IllegalStateException("Database belongs to event " + existing + ", not " + eventId);
            if (existing == null && meta(c, "total") != null && sum(c, "SELECT COUNT(*) FROM players") > 0)
                throw new IllegalStateException("Legacy database has no event ID. Back up and reconcile before binding event_id; see README.");
            setMeta(c, "event_id", eventId);
            if (meta(c, "total") == null) {
                setMeta(c, "total", Long.toString(totalCents));
                setMeta(c, "pool", Long.toString(totalCents));
                setMeta(c, "market_closed", "0");
                setMeta(c, "ended", "0");
                log(c, "init", null, totalCents, totalCents, null);
            }
            return null;
        });
    }

    public long pool() {
        return db.tx(Ledger::pool);
    }

    public boolean marketClosed() {
        return db.tx(c -> "1".equals(meta(c, "market_closed")));
    }

    public boolean ended() {
        return db.tx(c -> "1".equals(meta(c, "ended")));
    }

    public long balance(String ldId) {
        return db.tx(c -> balance(c, ldId));
    }

    /**
     * Sells items given as unit prices, most expensive first. Each item is sold only if the pool can
     * still cover it, so a nearly empty pool still buys the cheap stuff. When the pool can no
     * longer cover {@code minPrice}, the market closes for good.
     */
    public SaleResult sell(String ldId, long[] unitPrices, long minPrice, Function<SaleResult, PlayerStore.Body> snapshot) {
        if (minPrice <= 0) throw new IllegalArgumentException("minimum price must be positive");
        for (long price : unitPrices) if (price <= 0) throw new IllegalArgumentException("unit prices must be positive");
        return db.tx(c -> {
            requirePlaying(c, ldId);
            if ("1".equals(meta(c, "market_closed"))) {
                return new SaleResult(new boolean[unitPrices.length], 0, false);
            }
            long pool = pool(c);
            long total = 0;
            boolean[] sold = new boolean[unitPrices.length];
            Integer[] order = new Integer[unitPrices.length];
            for (int i = 0; i < order.length; i++) order[i] = i;
            java.util.Arrays.sort(order, (a, b) -> Long.compare(unitPrices[b], unitPrices[a]));
            for (int i : order) {
                long p = unitPrices[i];
                if (p > 0 && p <= pool) {
                    pool -= p;
                    total += p;
                    sold[i] = true;
                }
            }
            if (total > 0) {
                setPool(c, pool);
                addBalance(c, ldId, total);
                log(c, "sell", ldId, total, pool, null);
            }
            boolean closedNow = false;
            if (pool < minPrice) {
                setMeta(c, "market_closed", "1");
                log(c, "market_closed", null, 0, pool, null);
                closedNow = true;
            }
            SaleResult result = new SaleResult(sold, total, closedNow);
            if (total > 0) PlayerStore.saveBody(c, ldId, snapshot.apply(result));
            return result;
        });
    }

    /** Item limits, payment and the resulting inventory commit together. */
    public PurchaseResult buy(String ldId, long cents, String itemKey, int limit, PlayerStore.Body body) {
        return buy(ldId, cents, itemKey, limit, 1, body);
    }

    public PurchaseResult buy(String ldId, long cents, String itemKey, int limit, int amount, PlayerStore.Body body) {
        if (cents <= 0 || limit < 0 || amount < 1) throw new IllegalArgumentException("invalid shop price, amount or limit");
        return db.tx(c -> {
            requirePlaying(c, ldId);
            long bought = 0;
            try (PreparedStatement ps = c.prepareStatement("SELECT count FROM purchases WHERE ld_id=? AND item_key=?")) {
                ps.setString(1, ldId);
                ps.setString(2, itemKey);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) bought = rs.getLong(1); }
            }
            long nextCount = Math.addExact(bought, amount);
            if (limit > 0 && nextCount > limit) return PurchaseResult.LIMIT_REACHED;
            if (balance(c, ldId) < cents) return PurchaseResult.INSUFFICIENT;
            addBalance(c, ldId, -cents);
            long pool = Math.addExact(pool(c), cents);
            setPool(c, pool);
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO purchases(ld_id,item_key,count) VALUES (?,?,?) "
                    + "ON CONFLICT(ld_id,item_key) DO UPDATE SET count=excluded.count")) {
                ps.setString(1, ldId);
                ps.setString(2, itemKey);
                ps.setLong(3, nextCount);
                ps.executeUpdate();
            }
            PlayerStore.saveBody(c, ldId, body);
            log(c, "spend", ldId, cents, pool, itemKey);
            return PurchaseResult.BOUGHT;
        });
    }

    /** Console/NPC sales are all-or-nothing for the requested quantity. */
    public boolean sellExact(String ldId, long cents, long minPrice, PlayerStore.Body body) {
        if (cents <= 0 || minPrice <= 0) throw new IllegalArgumentException("invalid sale price");
        return db.tx(c -> {
            requirePlaying(c, ldId);
            if ("1".equals(meta(c, "market_closed")) || pool(c) < cents) return false;
            long remaining = pool(c) - cents;
            setPool(c, remaining);
            addBalance(c, ldId, cents);
            PlayerStore.saveBody(c, ldId, body);
            log(c, "sell", ldId, cents, remaining, "fishshop exact quantity");
            if (remaining < minPrice) {
                setMeta(c, "market_closed", "1");
                log(c, "market_closed", null, 0, remaining, null);
            }
            return true;
        });
    }

    /** Moves {@code percent}% (floored to cents) of the balance onto the ground. Empty when it rounds to 0. */
    public Optional<Coin> dropOnDeath(String ldId, int percent, String world, double x, double y, double z, PlayerStore.Body body) {
        return db.tx(c -> {
            requirePlaying(c, ldId);
            long amount = it.abnt.moyu.Money.percentFloor(balance(c, ldId), percent);
            PlayerStore.saveBody(c, ldId, body);
            if (amount <= 0) return Optional.<Coin>empty();
            addBalance(c, ldId, -amount);
            long id;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO ground_coins(cents, world, x, y, z, cx, cz, dropped_by, created_at) VALUES (?,?,?,?,?,?,?,?,?)",
                    PreparedStatement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, amount);
                ps.setString(2, world);
                ps.setDouble(3, x);
                ps.setDouble(4, y);
                ps.setDouble(5, z);
                ps.setInt(6, ((int) Math.floor(x)) >> 4);
                ps.setInt(7, ((int) Math.floor(z)) >> 4);
                ps.setString(8, ldId);
                ps.setLong(9, clock.now());
                ps.executeUpdate();
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    rs.next();
                    id = rs.getLong(1);
                }
            }
            log(c, "death_drop", ldId, amount, pool(c), "coin " + id);
            return Optional.of(new Coin(id, amount, world, x, y, z));
        });
    }

    /** Credits a ground coin to the picker. Returns 0 if someone else already got it. */
    public long pickupCoin(long coinId, String ldId) {
        return db.tx(c -> {
            requirePlaying(c, ldId);
            Long cents = null;
            try (PreparedStatement ps = c.prepareStatement("SELECT cents FROM ground_coins WHERE id = ?")) {
                ps.setLong(1, coinId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) cents = rs.getLong(1);
                }
            }
            if (cents == null) return 0L;
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM ground_coins WHERE id = ?")) {
                ps.setLong(1, coinId);
                ps.executeUpdate();
            }
            addBalance(c, ldId, cents);
            log(c, "pickup", ldId, cents, pool(c), "coin " + coinId);
            return cents;
        });
    }

    public List<Coin> coinsInChunk(String world, int cx, int cz) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, cents, world, x, y, z FROM ground_coins WHERE world = ? AND cx = ? AND cz = ?")) {
                ps.setString(1, world);
                ps.setInt(2, cx);
                ps.setInt(3, cz);
                return readCoins(ps);
            }
        });
    }

    public List<Coin> allCoins() {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT id, cents, world, x, y, z FROM ground_coins")) {
                return readCoins(ps);
            }
        });
    }

    /** Moves a ground coin (e.g. out of a zone that is about to be refilled). Amount is untouched. */
    public boolean moveCoin(long id, double x, double y, double z) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE ground_coins SET x = ?, y = ?, z = ?, cx = ?, cz = ? WHERE id = ?")) {
                ps.setDouble(1, x);
                ps.setDouble(2, y);
                ps.setDouble(3, z);
                ps.setInt(4, ((int) Math.floor(x)) >> 4);
                ps.setInt(5, ((int) Math.floor(z)) >> 4);
                ps.setLong(6, id);
                return ps.executeUpdate() == 1;
            }
        });
    }

    public boolean coinExists(long id) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM ground_coins WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    /**
     * Ends a player's round: freezes the balance into a payout row. Idempotent: a second call
     * returns -1 and changes nothing.
     */
    public long settle(String ldId, String outNo) {
        if (outNo == null || !outNo.matches("[\\x21-\\x7e]{1,64}")) throw new IllegalArgumentException("invalid outTransferNo");
        return db.tx(c -> {
            String state = state(c, ldId);
            if (!"playing".equals(state)) return -1L;
            long amount = balance(c, ldId);
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE players SET balance = 0, state = 'settled', settled_at = ?, inventory = NULL WHERE ld_id = ?")) {
                ps.setLong(1, clock.now());
                ps.setString(2, ldId);
                ps.executeUpdate();
            }
            if (amount > 0) {
                String username;
                try (PreparedStatement ps = c.prepareStatement("SELECT username FROM players WHERE ld_id = ?")) {
                    ps.setString(1, ldId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        username = rs.getString(1);
                    }
                }
                long now = clock.now();
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO payouts(out_no, ld_id, username, cents, status, created_at, updated_at) VALUES (?,?,?,?, 'pending', ?, ?)")) {
                    ps.setString(1, outNo);
                    ps.setString(2, ldId);
                    ps.setString(3, username);
                    ps.setLong(4, amount);
                    ps.setLong(5, now);
                    ps.setLong(6, now);
                    ps.executeUpdate();
                }
            }
            log(c, "settle", ldId, amount, pool(c), outNo);
            return amount;
        });
    }

    /** Hard deadline: returns every unclaimed ground coin to the pool and marks the event ended. */
    public long endEvent() {
        return db.tx(c -> {
            long ground = sum(c, "SELECT COALESCE(SUM(cents),0) FROM ground_coins");
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM ground_coins")) {
                ps.executeUpdate();
            }
            long pool = pool(c) + ground;
            setPool(c, pool);
            setMeta(c, "ended", "1");
            setMeta(c, "market_closed", "1");
            log(c, "end", null, ground, pool, "ground coins returned");
            return ground;
        });
    }

    public Audit audit() {
        return db.tx(c -> new Audit(
                Long.parseLong(meta(c, "total")),
                pool(c),
                sum(c, "SELECT COALESCE(SUM(balance),0) FROM players"),
                sum(c, "SELECT COALESCE(SUM(cents),0) FROM ground_coins"),
                sum(c, "SELECT COALESCE(SUM(cents),0) FROM payouts")));
    }

    // ---- helpers -------------------------------------------------------------------------

    private static List<Coin> readCoins(PreparedStatement ps) throws SQLException {
        List<Coin> out = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Coin(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getDouble(4), rs.getDouble(5), rs.getDouble(6)));
            }
        }
        return out;
    }

    private static void requirePlaying(Connection c, String ldId) throws SQLException {
        if ("1".equals(meta(c, "ended"))) throw new IllegalStateException("event has ended");
        if (!"playing".equals(state(c, ldId))) {
            throw new IllegalStateException("player " + ldId + " is not playing");
        }
    }

    static String state(Connection c, String ldId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT state FROM players WHERE ld_id = ?")) {
            ps.setString(1, ldId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static long balance(Connection c, String ldId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM players WHERE ld_id = ?")) {
            ps.setString(1, ldId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    private static void addBalance(Connection c, String ldId, long delta) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE players SET balance = balance + ? WHERE ld_id = ?")) {
            ps.setLong(1, delta);
            ps.setString(2, ldId);
            if (ps.executeUpdate() != 1) throw new IllegalStateException("no player " + ldId);
        }
    }

    private static long pool(Connection c) throws SQLException {
        return Long.parseLong(meta(c, "pool"));
    }

    private static void setPool(Connection c, long pool) throws SQLException {
        if (pool < 0) throw new IllegalStateException("pool would go negative");
        setMeta(c, "pool", Long.toString(pool));
    }

    private static long sum(Connection c, String sql) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    static String meta(Connection c, String k) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT v FROM meta WHERE k = ?")) {
            ps.setString(1, k);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    static void setMeta(Connection c, String k, String v) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO meta(k, v) VALUES (?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v")) {
            ps.setString(1, k);
            ps.setString(2, v);
            ps.executeUpdate();
        }
    }

    private void log(Connection c, String kind, String ldId, long cents, long poolAfter, String note) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO ledger_log(ts, kind, ld_id, cents, pool_after, note) VALUES (?,?,?,?,?,?)")) {
            ps.setLong(1, clock.now());
            ps.setString(2, kind);
            ps.setString(3, ldId);
            ps.setLong(4, cents);
            ps.setLong(5, poolAfter);
            ps.setString(6, note);
            ps.executeUpdate();
        }
    }
}
