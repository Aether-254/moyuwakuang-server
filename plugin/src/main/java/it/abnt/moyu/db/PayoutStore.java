package it.abnt.moyu.db;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Durable outbox. Bind each request to its endpoint/key before it leaves the process. */
public final class PayoutStore {
    public record Payout(String outNo, String ldId, String username, long cents, String status,
                         int attempts, String lastError, String apiScope, String remark) {}

    private static final String COLUMNS = "out_no,ld_id,username,cents,status,attempts,last_error,api_scope,remark";
    private static final String SCOPE_CHANGED = "API key or endpoint changed; restore the original configuration before retrying";
    private final Db db;
    private final Ledger.Clock clock;

    public PayoutStore(Db db, Ledger.Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public List<Payout> due(int limit) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS
                    + " FROM payouts WHERE status='pending' AND next_at<=? ORDER BY created_at,out_no LIMIT ?")) {
                ps.setLong(1, clock.now());
                ps.setInt(2, limit);
                return read(ps);
            }
        });
    }

    public List<Payout> byStatus(String status) { return select("status", status); }
    public List<Payout> forPlayer(String ldId) { return select("ld_id", ldId); }

    private List<Payout> select(String column, String value) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + " FROM payouts WHERE " + column + "=? ORDER BY created_at")) {
                ps.setString(1, value);
                return read(ps);
            }
        });
    }

    /** Single worker only. Persist attempt and scope BEFORE sending, including the first attempt. */
    public Optional<Payout> prepare(String outNo, String scope) {
        if (scope == null || scope.isBlank()) throw new IllegalArgumentException("API scope is required");
        return db.tx(c -> {
            Payout p;
            try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + " FROM payouts WHERE out_no=?")) {
                ps.setString(1, outNo);
                List<Payout> rows = read(ps);
                if (rows.isEmpty() || !rows.getFirst().status().equals("pending")) return Optional.empty();
                p = rows.getFirst();
            }
            if (p.apiScope() != null && !p.apiScope().equals(scope)) {
                try (PreparedStatement ps = c.prepareStatement("UPDATE payouts SET status='blocked',last_error=?,updated_at=? WHERE out_no=?")) {
                    ps.setString(1, SCOPE_CHANGED);
                    ps.setLong(2, clock.now());
                    ps.setString(3, outNo);
                    ps.executeUpdate();
                }
                return Optional.empty();
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE payouts SET api_scope=?,attempts=attempts+1,updated_at=? WHERE out_no=?")) {
                ps.setString(1, scope);
                ps.setLong(2, clock.now());
                ps.setString(3, outNo);
                ps.executeUpdate();
            }
            return Optional.of(new Payout(p.outNo(), p.ldId(), p.username(), p.cents(), p.status(),
                    p.attempts() + 1, p.lastError(), scope, p.remark()));
        });
    }

    public void markSent(String outNo, String hbId) { update(outNo, "sent", null, 0, hbId); }
    public void markFailed(String outNo, String error) { update(outNo, "failed", error, 0, null); }
    /** Rehearsal only: the API accepted a dryRun transfer; no money moved. */
    public void markDryRun(String outNo) { update(outNo, "dry_run", null, 0, null); }
    public void block(String outNo, String error) { update(outNo, "blocked", error, 0, null); }
    public void retryLater(String outNo, String error, long delayMs) {
        update(outNo, "pending", error, Math.addExact(clock.now(), Math.max(1000, delayMs)), null);
    }

    /** Original-scope retries also recover a restored key; receipt conflicts still need reconciliation. */
    public int requeueFailed(String scope) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE payouts SET status='pending',next_at=0,updated_at=? "
                    + "WHERE (status='failed' OR (status='blocked' AND last_error=?)) AND api_scope=?")) {
                ps.setLong(1, clock.now());
                ps.setString(2, SCOPE_CHANGED);
                ps.setString(3, scope);
                return ps.executeUpdate();
            }
        });
    }

    public long sentTotal() {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT COALESCE(SUM(cents),0) FROM payouts WHERE status='sent'");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        });
    }

    private void update(String outNo, String status, String error, long nextAt, String hbId) {
        db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE payouts SET status=?,last_error=?,next_at=?,"
                    + "hb_id=COALESCE(?,hb_id),updated_at=? WHERE out_no=? AND status='pending'")) {
                ps.setString(1, status);
                ps.setString(2, error);
                ps.setLong(3, nextAt);
                ps.setString(4, hbId);
                ps.setLong(5, clock.now());
                ps.setString(6, outNo);
                ps.executeUpdate();
            }
            return null;
        });
    }

    private static List<Payout> read(PreparedStatement ps) throws SQLException {
        List<Payout> out = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) out.add(new Payout(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                    rs.getString(5), rs.getInt(6), rs.getString(7), rs.getString(8), rs.getString(9)));
        }
        return out;
    }
}
