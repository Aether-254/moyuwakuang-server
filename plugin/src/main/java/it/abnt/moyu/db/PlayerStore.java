package it.abnt.moyu.db;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Per-account game state that outlives a connection (inventory, position, time left). */
public final class PlayerStore {
    public record Body(byte[] inventory, String location, double health, int food, double saturation, long remainingMs) {}

    public record Row(String ldId, String username, String state, long balance, long remainingMs, int totemsBought,
                      byte[] inventory, String location, Double health, Integer food, Double saturation) {
        public boolean playing() {
            return "playing".equals(state);
        }
    }

    private final Db db;
    private final Ledger.Clock clock;

    public PlayerStore(Db db, Ledger.Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public Optional<Row> get(String ldId) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT ld_id, username, state, balance, remaining_ms, totems_bought, inventory, location, health, food, saturation FROM players WHERE ld_id = ?")) {
                ps.setString(1, ldId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return Optional.<Row>empty();
                    return Optional.of(new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5),
                            rs.getInt(6), rs.getBytes(7), rs.getString(8),
                            rs.getObject(9) == null ? null : rs.getDouble(9),
                            rs.getObject(10) == null ? null : rs.getInt(10),
                            rs.getObject(11) == null ? null : rs.getDouble(11)));
                }
            }
        });
    }

    /** Creates a fresh round for an account. Returns false if the account already has one. */
    public boolean create(String ldId, String username, long remainingMs) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT OR IGNORE INTO players(ld_id, username, state, balance, remaining_ms, created_at) VALUES (?, ?, 'playing', 0, ?, ?)")) {
                ps.setString(1, ldId);
                ps.setString(2, username);
                ps.setLong(3, remainingMs);
                ps.setLong(4, clock.now());
                return ps.executeUpdate() == 1;
            }
        });
    }

    /** Keeps the username in step with the latest web login, since the payout API checks it. */
    public void updateUsername(String ldId, String username) {
        db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE players SET username = ? WHERE ld_id = ? AND state = 'playing'")) {
                ps.setString(1, username);
                ps.setString(2, ldId);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void saveBody(String ldId, Body body) {
        db.tx(c -> {
            saveBody(c, ldId, body);
            return null;
        });
    }

    static void saveBody(Connection c, String ldId, Body body) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE players SET inventory = ?, location = ?, health = ?, food = ?, saturation = ?, remaining_ms = ? WHERE ld_id = ? AND state = 'playing'")) {
            ps.setBytes(1, body.inventory());
            ps.setString(2, body.location());
            ps.setDouble(3, body.health());
            ps.setInt(4, body.food());
            ps.setDouble(5, body.saturation());
            ps.setLong(6, Math.max(0, body.remainingMs()));
            ps.setString(7, ldId);
            if (ps.executeUpdate() != 1) throw new IllegalStateException("cannot save inactive player " + ldId);
        }
    }

    public List<String> playingIds() {
        return db.tx(c -> {
            List<String> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT ld_id FROM players WHERE state = 'playing'");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            }
            return out;
        });
    }
}
