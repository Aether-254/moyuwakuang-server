package it.abnt.moyu.db;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * Single SQLite connection shared by the game thread, the web server and the payout worker.
 * Every access goes through {@link #tx}, which is synchronized, so all ledger mutations are
 * serialized and atomic.
 */
public final class Db implements AutoCloseable {
    @FunctionalInterface
    public interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    private final Connection conn;

    public Db(Path file) throws SQLException {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("sqlite-jdbc missing", e);
        }
        conn = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
        try (Statement s = conn.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA synchronous=FULL");
            s.execute("PRAGMA foreign_keys=ON");
        }
        migrate();
    }

    private void migrate() throws SQLException {
        String[] ddl = {
            """
            CREATE TABLE IF NOT EXISTS meta (
              k TEXT PRIMARY KEY,
              v TEXT NOT NULL
            )""",
            // One row per LINUX DO account. state: playing | settled
            """
            CREATE TABLE IF NOT EXISTS players (
              ld_id TEXT PRIMARY KEY,
              username TEXT NOT NULL,
              state TEXT NOT NULL,
              balance INTEGER NOT NULL DEFAULT 0 CHECK (balance >= 0),
              remaining_ms INTEGER NOT NULL,
              totems_bought INTEGER NOT NULL DEFAULT 0,
              inventory BLOB,
              location TEXT,
              health REAL,
              food INTEGER,
              saturation REAL,
              created_at INTEGER NOT NULL,
              settled_at INTEGER
            )""",
            """
            CREATE TABLE IF NOT EXISTS ground_coins (
              id INTEGER PRIMARY KEY AUTOINCREMENT,
              cents INTEGER NOT NULL CHECK (cents > 0),
              world TEXT NOT NULL,
              x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL,
              cx INTEGER NOT NULL, cz INTEGER NOT NULL,
              dropped_by TEXT,
              created_at INTEGER NOT NULL
            )""",
            "CREATE INDEX IF NOT EXISTS ground_coins_chunk ON ground_coins(world, cx, cz)",
            // status: pending | sent | failed | blocked
            """
            CREATE TABLE IF NOT EXISTS payouts (
              out_no TEXT PRIMARY KEY,
              ld_id TEXT NOT NULL,
              username TEXT NOT NULL,
              cents INTEGER NOT NULL CHECK (cents > 0),
              status TEXT NOT NULL,
              attempts INTEGER NOT NULL DEFAULT 0,
              next_at INTEGER NOT NULL DEFAULT 0,
              last_error TEXT,
              hb_id TEXT,
              api_scope TEXT,
              remark TEXT NOT NULL DEFAULT '摸鱼挖矿 结算',
              created_at INTEGER NOT NULL,
              updated_at INTEGER NOT NULL
            )""",
            """
            CREATE TABLE IF NOT EXISTS purchases (
              ld_id TEXT NOT NULL REFERENCES players(ld_id),
              item_key TEXT NOT NULL,
              count INTEGER NOT NULL CHECK (count >= 0),
              PRIMARY KEY (ld_id, item_key)
            )""",
            """
            CREATE TABLE IF NOT EXISTS ledger_log (
              id INTEGER PRIMARY KEY AUTOINCREMENT,
              ts INTEGER NOT NULL,
              kind TEXT NOT NULL,
              ld_id TEXT,
              cents INTEGER NOT NULL,
              pool_after INTEGER NOT NULL,
              note TEXT
            )""",
            """
            CREATE TABLE IF NOT EXISTS login_codes (
              code TEXT PRIMARY KEY,
              ld_id TEXT NOT NULL,
              username TEXT NOT NULL,
              expires_at INTEGER NOT NULL
            )""",
            """
            CREATE TABLE IF NOT EXISTS web_sessions (
              token TEXT PRIMARY KEY,
              ld_id TEXT NOT NULL,
              username TEXT NOT NULL,
              expires_at INTEGER NOT NULL
            )""",
            """
            CREATE TABLE IF NOT EXISTS regen (
              world TEXT NOT NULL,
              x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL,
              material TEXT NOT NULL,
              due_at INTEGER NOT NULL,
              PRIMARY KEY (world, x, y, z)
            )""",
        };
        conn.setAutoCommit(false);
        try (Statement s = conn.createStatement()) {
            for (String sql : ddl) {
                s.execute(sql);
            }
            if (!hasColumn("payouts", "api_scope")) {
                s.execute("ALTER TABLE payouts ADD COLUMN api_scope TEXT");
                // Older versions could have sent a request without recording its key, even at attempts=0.
                s.execute("UPDATE payouts SET status='blocked', api_scope='legacy-unknown', "
                        + "last_error='Legacy payout: reconcile with the original API key before retrying' WHERE status!='sent'");
            }
            if (!hasColumn("payouts", "remark")) {
                s.execute("ALTER TABLE payouts ADD COLUMN remark TEXT NOT NULL DEFAULT '摸鱼挖矿 结算'");
            }
            s.execute("INSERT OR IGNORE INTO purchases(ld_id,item_key,count) SELECT ld_id,'totem',totems_bought FROM players WHERE totems_bought>0");
            conn.commit();
        } catch (SQLException | RuntimeException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(true);
        }
    }

    private boolean hasColumn(String table, String column) throws SQLException {
        try (Statement s = conn.createStatement(); ResultSet rs = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rs.next()) if (column.equals(rs.getString("name"))) return true;
            return false;
        }
    }

    /** Runs work in one transaction. Rolls back on any exception. */
    public synchronized <T> T tx(Work<T> work) {
        try {
            conn.setAutoCommit(false);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new DbException(e);
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        conn.close();
    }

    public static final class DbException extends RuntimeException {
        public DbException(Throwable cause) {
            super(cause);
        }
    }
}
