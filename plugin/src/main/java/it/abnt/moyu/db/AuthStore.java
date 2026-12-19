package it.abnt.moyu.db;

import java.security.SecureRandom;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Locale;

/** One-time in-game login codes and browser sessions, both issued by the web page. */
public final class AuthStore {
    public record Identity(String ldId, String username) {}

    // No 0/O/1/I/L so codes read cleanly in Minecraft's font.
    private static final char[] ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Db db;
    private final Ledger.Clock clock;

    public AuthStore(Db db, Ledger.Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    /** Issues a fresh code and invalidates this account's older codes. */
    public String issueCode(Identity who, long ttlMs) {
        if (ttlMs <= 0) throw new IllegalArgumentException("code TTL must be positive");
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) sb.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
        String code = sb.toString();
        db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM login_codes WHERE ld_id = ? OR expires_at < ?")) {
                ps.setString(1, who.ldId());
                ps.setLong(2, clock.now());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO login_codes(code, ld_id, username, expires_at) VALUES (?,?,?,?)")) {
                ps.setString(1, code);
                ps.setString(2, who.ldId());
                ps.setString(3, who.username());
                ps.setLong(4, Math.addExact(clock.now(), ttlMs));
                ps.executeUpdate();
            }
            return null;
        });
        return code;
    }

    /** Consumes a code. Codes are single use. */
    public Optional<Identity> consumeCode(String raw) {
        if (raw == null) return Optional.empty();
        String code = raw.trim().toUpperCase(Locale.ROOT).replace("-", "");
        return db.tx(c -> {
            Identity who = null;
            try (PreparedStatement ps = c.prepareStatement("SELECT ld_id, username, expires_at FROM login_codes WHERE code = ?")) {
                ps.setString(1, code);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && rs.getLong(3) > clock.now()) who = new Identity(rs.getString(1), rs.getString(2));
                }
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM login_codes WHERE code = ?")) {
                ps.setString(1, code);
                ps.executeUpdate();
            }
            return Optional.ofNullable(who);
        });
    }

    public String createSession(Identity who, long ttlMs) {
        if (ttlMs <= 0) throw new IllegalArgumentException("session TTL must be positive");
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        String token = HexFormat.of().formatHex(b);
        db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM web_sessions WHERE expires_at < ?")) {
                ps.setLong(1, clock.now());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO web_sessions(token, ld_id, username, expires_at) VALUES (?,?,?,?)")) {
                ps.setString(1, token);
                ps.setString(2, who.ldId());
                ps.setString(3, who.username());
                ps.setLong(4, Math.addExact(clock.now(), ttlMs));
                ps.executeUpdate();
            }
            return null;
        });
        return token;
    }

    public Optional<Identity> session(String token) {
        if (token == null || token.length() != 64) return Optional.empty();
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT ld_id, username FROM web_sessions WHERE token = ? AND expires_at > ?")) {
                ps.setString(1, token);
                ps.setLong(2, clock.now());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(new Identity(rs.getString(1), rs.getString(2))) : Optional.<Identity>empty();
                }
            }
        });
    }

    public void revokeSession(String token) {
        if (token == null) return;
        db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM web_sessions WHERE token=?")) {
                ps.setString(1, token);
                ps.executeUpdate();
            }
            return null;
        });
    }
}
