package it.abnt.moyu;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;

import java.time.OffsetDateTime;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed view of config.yml. Fails loudly on bad values instead of guessing. */
public final class GameConfig {
    public record Ore(String key, String name, Material item, long price, int regenMin, int regenMax) {}

    public record ShopItem(String key, String name, long price, List<ItemSpec> items, int limit) {}

    public record ItemSpec(Material material, int amount) {
        public ItemStack stack() {
            return new ItemStack(material, amount);
        }
    }

    public final String eventId;
    public final long poolCents;
    /** event.pool: "unlimited" — no prize pool: sales are never capped and the market never closes. */
    public final boolean unlimitedPool;
    /** mode: edit — map-editing server: only the admins may enter (as OP builders); no game runs. */
    public final boolean editMode;
    /** Stand-in pool for unlimited mode, so the ledger's conservation check keeps working unchanged. */
    public static final long UNLIMITED_POOL_CENTS = 1_000_000_000_000_000L;
    public final long msPerPlayer;
    /** event.minutes-per-player: "unlimited" (public test) — no per-player clock; only the deadline ends rounds. */
    public final boolean unlimitedTime;
    public final long deadlineMs;
    public final int deathDropPercent;
    public final int minTrustLevel;
    public final String ownerLdId;
    /** LINUX DO ids that get OP after /login (staff, not players). The owner is always one. */
    public final java.util.Set<String> adminLdIds;
    public final Location spawn, sell, limbo;
    public final double safeRadius;
    public final int spawnProtectSeconds, spawnBreakDistance, portalProtectSeconds;
    public final int combatTagSeconds, cashoutStandSeconds;
    public final Map<Material, Ore> oreByBlock = new EnumMap<>(Material.class);
    public final Map<String, Ore> oreByKey = new LinkedHashMap<>();
    public final long minOrePrice;
    public final Map<String, ShopItem> shop = new LinkedHashMap<>();
    public final List<ItemSpec> kit = new ArrayList<>();
    public final String webBind, publicUrl, javaHelp, webHelp;
    /** Link that opens the web client and joins the server straight away; empty when not configured. */
    public final String playUrl;
    public final int webPort, codeMinutes;
    public final String ldClientId, ldClientSecret, ldAuthorizeUrl, ldTokenUrl, ldUserUrl;
    public final String hbBaseUrl, hbApiKey;

    public GameConfig(FileConfiguration c) {
        eventId = require(c.getString("event.id"), "event.id");
        if (!eventId.matches("[A-Za-z0-9_-]{1,24}")) throw new IllegalArgumentException("event.id must be [A-Za-z0-9_-]{1,24}");
        String mode = c.getString("mode", "event").trim();
        if (!mode.equals("event") && !mode.equals("edit")) throw new IllegalArgumentException("mode must be event or edit");
        editMode = mode.equals("edit");
        String pool = c.getString("event.pool", "unlimited").trim();
        unlimitedPool = pool.equalsIgnoreCase("unlimited");
        poolCents = unlimitedPool ? UNLIMITED_POOL_CENTS : Money.parse(pool);
        if (poolCents <= 0) throw new IllegalArgumentException("event.pool must be positive");
        String minutes = c.getString("event.minutes-per-player", "30").trim();
        unlimitedTime = minutes.equalsIgnoreCase("unlimited");
        // A century stands in for "no limit", so the clock code needs no special case.
        msPerPlayer = unlimitedTime ? 100L * 365 * 24 * 3600_000L : Math.multiplyExact(Long.parseLong(minutes), 60_000L);
        if (msPerPlayer <= 0) throw new IllegalArgumentException("event.minutes-per-player must be positive");
        // Required: without it a paused player could sit on a balance forever and nobody gets paid.
        String deadline = c.getString("event.deadline", "").trim();
        if (deadline.isEmpty()) throw new IllegalArgumentException("event.deadline is required, e.g. \"2026-12-31T22:00:00+08:00\"");
        try {
            deadlineMs = OffsetDateTime.parse(deadline).toInstant().toEpochMilli();
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("event.deadline must be ISO-8601 with an offset, e.g. \"2026-12-31T22:00:00+08:00\"", e);
        }
        double multiplier = c.getDouble("event.ore-price-multiplier", 1.0);
        if (!Double.isFinite(multiplier) || multiplier < 0.0001 || multiplier > 100)
            throw new IllegalArgumentException("event.ore-price-multiplier must be between 0.0001 and 100");
        int multiplierBp = Math.toIntExact(Math.round(multiplier * 10000));
        deathDropPercent = c.getInt("event.death-drop-percent", 15);
        minTrustLevel = c.getInt("event.min-trust-level", 0);
        range(deathDropPercent, 0, 100, "event.death-drop-percent");
        range(minTrustLevel, 0, 4, "event.min-trust-level");
        ownerLdId = c.getString("event.owner-ld-id", "");
        java.util.Set<String> admins = new java.util.HashSet<>();
        for (Object o : c.getList("event.admins", java.util.List.of())) {
            String id = String.valueOf(o).trim();
            // Numeric LINUX DO id (preferred), or "user:<username>" until the id is known. Both come from OAuth.
            if (id.matches("[1-9][0-9]{0,18}")) admins.add(id);
            else if (id.matches("user:[A-Za-z0-9_.\\-]{1,60}")) admins.add(id.toLowerCase(java.util.Locale.ROOT));
            else throw new IllegalArgumentException("event.admins entries must be a LINUX DO numeric id or user:<username>, got " + id);
        }
        if (!ownerLdId.isBlank()) admins.add(ownerLdId);
        adminLdIds = java.util.Set.copyOf(admins);

        spawn = location(c.getConfigurationSection("locations.spawn"));
        sell = location(c.getConfigurationSection("locations.sell"));
        limbo = location(c.getConfigurationSection("locations.limbo"));
        safeRadius = c.getDouble("safe-zone-radius", 20);
        spawnProtectSeconds = c.getInt("protection.spawn-seconds", 10);
        spawnBreakDistance = c.getInt("protection.spawn-break-distance", 15);
        portalProtectSeconds = c.getInt("protection.portal-seconds", 5);
        combatTagSeconds = c.getInt("combat-tag-seconds", 10);
        cashoutStandSeconds = c.getInt("cashout-stand-seconds", 5);
        if (!Double.isFinite(safeRadius) || safeRadius < 0) throw new IllegalArgumentException("invalid safe-zone-radius");
        range(spawnProtectSeconds, 0, 3600, "protection.spawn-seconds");
        range(spawnBreakDistance, 0, 10000, "protection.spawn-break-distance");
        range(portalProtectSeconds, 0, 3600, "protection.portal-seconds");
        range(combatTagSeconds, 0, 3600, "combat-tag-seconds");
        range(cashoutStandSeconds, 0, 3600, "cashout-stand-seconds");

        ConfigurationSection ores = c.getConfigurationSection("ores");
        if (ores == null || ores.getKeys(false).isEmpty()) throw new IllegalArgumentException("ores must not be empty");
        long min = Long.MAX_VALUE;
        for (String key : ores.getKeys(false)) {
            ConfigurationSection o = ores.getConfigurationSection(key);
            if (o == null) throw new IllegalArgumentException("invalid ore " + key);
            List<Integer> regen = o.getIntegerList("regen");
            Ore ore = new Ore(key, o.getString("name", key), material(o.getString("item")),
                    Money.scale(Money.parse(o.getString("price")), multiplierBp),
                    regen.isEmpty() ? 120 : regen.get(0), regen.isEmpty() ? 120 : regen.size() < 2 ? regen.get(0) : regen.get(1));
            if (ore.regenMin() <= 0 || ore.regenMax() < ore.regenMin() || !ore.item().isItem())
                throw new IllegalArgumentException("invalid ore item or regeneration range: " + key);
            if (o.getStringList("blocks").isEmpty()) throw new IllegalArgumentException("ore blocks missing: " + key);
            for (String b : o.getStringList("blocks")) {
                Material block = material(b);
                if (!block.isBlock() || oreByBlock.putIfAbsent(block, ore) != null)
                    throw new IllegalArgumentException("invalid or duplicate ore block: " + b);
            }
            oreByKey.put(key, ore);
            min = Math.min(min, ore.price());
        }
        minOrePrice = min;

        ConfigurationSection shopSec = c.getConfigurationSection("shop");
        if (shopSec == null) throw new IllegalArgumentException("shop is required");
        for (String key : shopSec.getKeys(false)) {
            ConfigurationSection s = shopSec.getConfigurationSection(key);
            if (s == null) throw new IllegalArgumentException("invalid shop item " + key);
            List<ItemSpec> items = new ArrayList<>();
            for (String spec : s.getStringList("items")) items.add(spec(spec));
            long price = Money.parse(s.getString("price"));
            int limit = s.getInt("limit", 0);
            if (price <= 0 || limit < 0 || items.isEmpty()) throw new IllegalArgumentException("invalid shop entry: " + key);
            shop.put(key, new ShopItem(key, s.getString("name", key), price, items, limit));
        }
        for (String spec : c.getStringList("kit")) kit.add(spec(spec));
        if (kit.isEmpty()) throw new IllegalArgumentException("kit must not be empty");

        webBind = c.getString("web.bind", "0.0.0.0");
        webPort = c.getInt("web.port", 8765);
        publicUrl = stripSlash(c.getString("web.public-url", ""));
        codeMinutes = c.getInt("web.code-minutes", 10);
        range(webPort, 1, 65535, "web.port");
        range(codeMinutes, 1, 60, "web.code-minutes");
        URI publicUri = URI.create(publicUrl);
        if (publicUri.getHost() == null || publicUri.getUserInfo() != null || publicUri.getQuery() != null || publicUri.getFragment() != null
                || publicUri.getPath() != null && !publicUri.getPath().isEmpty()
                || !("https".equals(publicUri.getScheme()) || "http".equals(publicUri.getScheme())))
            throw new IllegalArgumentException("web.public-url must be an HTTP(S) origin, without a path");
        javaHelp = c.getString("web.java-help", "");
        webHelp = c.getString("web.web-help", "");
        playUrl = playUrl(c.getString("web.game-client", ""), c.getString("web.game-server", ""));
        ldClientId = c.getString("web.linuxdo.client-id", "");
        ldClientSecret = orEnv(c.getString("web.linuxdo.client-secret", ""), "LINUXDO_CLIENT_SECRET");
        ldAuthorizeUrl = c.getString("web.linuxdo.authorize-url");
        ldTokenUrl = c.getString("web.linuxdo.token-url");
        ldUserUrl = c.getString("web.linuxdo.user-url");
        hbBaseUrl = c.getString("hb.base-url", "https://hb.lafi.sh/api/open");
        hbApiKey = orEnv(c.getString("hb.api-key", ""), "HB_API_KEY");
    }

    public boolean isAdmin(String ldId, String username) {
        return (ldId != null && adminLdIds.contains(ldId))
                || (username != null && adminLdIds.contains("user:" + username.toLowerCase(java.util.Locale.ROOT)));
    }

    public String outNo(String ldId) {
        return "mc-" + eventId + "-" + ldId;
    }

    /** The web client reads ?server= and joins that address on load, so players type nothing. */
    static String playUrl(String client, String server) {
        if (server == null || server.isBlank()) return "";
        URI ws = URI.create(server.trim());
        if (ws.getHost() == null || ws.getUserInfo() != null || !("wss".equals(ws.getScheme()) || "ws".equals(ws.getScheme())))
            throw new IllegalArgumentException("web.game-server must be a ws:// or wss:// address");
        URI page = URI.create(require(client, "web.game-client").trim());
        if (page.getHost() == null || page.getUserInfo() != null || page.getQuery() != null || page.getFragment() != null
                || !("https".equals(page.getScheme()) || "http".equals(page.getScheme())))
            throw new IllegalArgumentException("web.game-client must be an HTTP(S) page without a query");
        return page + "?server=" + java.net.URLEncoder.encode(ws.toString(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String require(String v, String key) {
        if (v == null || v.isBlank()) throw new IllegalArgumentException(key + " is required");
        return v;
    }

    private static String orEnv(String v, String env) {
        if (v != null && !v.isBlank()) return v;
        String e = System.getenv(env);
        return e == null ? "" : e;
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static Material material(String name) {
        Material m = Material.matchMaterial(require(name, "material"));
        if (m == null) throw new IllegalArgumentException("unknown material " + name);
        return m;
    }

    private static ItemSpec spec(String s) {
        String[] parts = s.split(":");
        Material m = material(parts[0]);
        int amount = parts.length > 1 ? Integer.parseInt(parts[1]) : 1;
        if (parts.length > 2 || !m.isItem() || m.isAir() || amount <= 0 || amount > m.getMaxStackSize())
            throw new IllegalArgumentException("invalid item specification: " + s);
        return new ItemSpec(m, amount);
    }

    private static Location location(ConfigurationSection s) {
        if (s == null) throw new IllegalArgumentException("location is required");
        World w = Bukkit.getWorld(require(s.getString("world"), "location world"));
        if (w == null) throw new IllegalArgumentException("world not loaded: " + s.getString("world"));
        return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), (float) s.getDouble("yaw"), 0f);
    }

    private static void range(int value, int min, int max, String key) {
        if (value < min || value > max) throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
    }
}
