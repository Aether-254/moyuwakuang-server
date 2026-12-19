package it.abnt.moyu.db;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/** Mined ore blocks waiting to grow back. Persisted so a restart does not strip the mine. */
public final class RegenStore {
    public record Entry(String world, int x, int y, int z, String material) {}

    private final Db db;

    public RegenStore(Db db) {
        this.db = db;
    }

    public void put(Entry e, long dueAt) {
        db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO regen(world, x, y, z, material, due_at) VALUES (?,?,?,?,?,?) "
                            + "ON CONFLICT(world, x, y, z) DO UPDATE SET material = excluded.material, due_at = excluded.due_at")) {
                ps.setString(1, e.world());
                ps.setInt(2, e.x());
                ps.setInt(3, e.y());
                ps.setInt(4, e.z());
                ps.setString(5, e.material());
                ps.setLong(6, dueAt);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public List<Entry> due(long now, int limit) {
        return db.tx(c -> {
            List<Entry> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT world, x, y, z, material FROM regen WHERE due_at <= ? LIMIT ?")) {
                ps.setLong(1, now);
                ps.setInt(2, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(new Entry(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getString(5)));
                }
            }
            return out;
        });
    }

    public void delete(Entry e) {
        db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM regen WHERE world = ? AND x = ? AND y = ? AND z = ?")) {
                ps.setString(1, e.world());
                ps.setInt(2, e.x());
                ps.setInt(3, e.y());
                ps.setInt(4, e.z());
                ps.executeUpdate();
            }
            return null;
        });
    }
}
