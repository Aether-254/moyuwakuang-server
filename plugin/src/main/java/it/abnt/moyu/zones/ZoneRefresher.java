package it.abnt.moyu.zones;

import it.abnt.moyu.db.Ledger;
import it.abnt.moyu.game.CoinManager;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;

/**
 * Every {@code refresh-seconds}: warn, then rewrite all ore zones (fresh stone/deepslate + ores)
 * and all breakable_and_reset zones (back to the snapshot), a few thousand blocks per tick.
 * Blocks within {@code pocket} of a player are skipped so nobody is buried alive.
 */
public final class ZoneRefresher {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private record Section(World world, String dim, long key, byte[] types) {}

    private final ZoneMap zones;
    private final OreGenerator generator;
    private final ResetSnapshot snapshot;
    private final CoinManager coins;
    private final Ledger ledger;
    private final Logger log;
    private final long periodMs, warnMs;
    private final int perTick, pocket;
    private final Random rnd = new Random();
    private final Map<Material, BlockData> dataCache = new EnumMap<>(Material.class);

    private long nextAt;
    private boolean warned;
    private Deque<Section> queue;
    private Map<String, OreGenerator.Plan> plan;
    private Section current;
    private int index;
    private long changed, skipped;
    private long startedAt;

    public ZoneRefresher(ZoneMap zones, OreGenerator generator, ResetSnapshot snapshot, CoinManager coins, Ledger ledger,
                         Logger log, int periodSeconds, int warnSeconds, int perTick, int pocket) {
        this.zones = zones;
        this.generator = generator;
        this.snapshot = snapshot;
        this.coins = coins;
        this.ledger = ledger;
        this.log = log;
        this.periodMs = periodSeconds * 1000L;
        this.warnMs = warnSeconds * 1000L;
        this.perTick = perTick;
        this.pocket = pocket;
        this.nextAt = System.currentTimeMillis() + periodMs;
        // Layer boundaries depend only on the zones file, so the transition bands are computed once.
        generator.computeBoundaries(zoneData());
    }

    public boolean running() {
        return queue != null;
    }

    public long secondsLeft() {
        return Math.max(0, (nextAt - System.currentTimeMillis()) / 1000);
    }

    /** Starts a refresh right away (admin), skipping the warning. */
    public void refreshNow() {
        if (!running()) start();
    }

    /** Runs every tick. */
    public void tick() {
        if (!zones.enabled()) return;
        long now = System.currentTimeMillis();
        if (running()) {
            work();
            return;
        }
        if (!warned && now >= nextAt - warnMs) {
            warned = true;
            Bukkit.broadcast(MM.deserialize("<gold>⚠ 矿区将在 " + (warnMs / 1000) + " 秒后刷新，待在矿区里会被封进石头（身边会留出一小块空间）</gold>"));
        }
        if (now >= nextAt) start();
    }

    private void start() {
        startedAt = System.currentTimeMillis();
        queue = new ArrayDeque<>();
        plan = new java.util.HashMap<>();
        for (Map.Entry<String, Map<Long, byte[]>> d : zones.all().entrySet()) {
            World w = ZoneMap.world(d.getKey());
            if (w == null) continue;
            for (Map.Entry<Long, byte[]> s : d.getValue().entrySet()) {
                if (needsWork(s.getValue())) queue.add(new Section(w, d.getKey(), s.getKey(), s.getValue()));
            }
            plan.put(d.getKey(), generator.plan(zoneData(), d.getKey(), rnd));
        }
        moveCoinsOut();
        changed = skipped = 0;
        current = null;
        index = 0;
    }

    private ZoneData zoneData() {
        ZoneData z = new ZoneData();
        z.all().putAll(zones.all());
        return z;
    }

    private static boolean needsWork(byte[] s) {
        for (byte b : s) {
            if (b == ZoneType.ORES_DEEP.id || b == ZoneType.ORES_SHALLOW.id || b == ZoneType.BREAKABLE_AND_RESET.id) return true;
        }
        return false;
    }

    /** Coins lying inside an ore zone would end up inside stone; lift them to open air above. */
    private void moveCoinsOut() {
        for (Ledger.Coin c : ledger.allCoins()) {
            World w = Bukkit.getWorld(c.world());
            if (w == null) continue;
            int x = (int) Math.floor(c.x()), y = (int) Math.floor(c.y()), z = (int) Math.floor(c.z());
            ZoneType t = zones.type(w, x, y, z);
            if (t != ZoneType.ORES_DEEP && t != ZoneType.ORES_SHALLOW) continue;
            int ny = y;
            while (ny < w.getMaxHeight() - 1) {
                ZoneType nt = zones.type(w, x, ny, z);
                if (nt != ZoneType.ORES_DEEP && nt != ZoneType.ORES_SHALLOW && w.getBlockAt(x, ny, z).isPassable()) break;
                ny++;
            }
            coins.relocate(c, new Location(w, x + 0.5, ny + 0.25, z + 0.5));
        }
    }

    private void work() {
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        int budget = perTick;
        while (budget > 0) {
            if (current == null) {
                current = queue.poll();
                index = 0;
                if (current == null) {
                    finish();
                    return;
                }
            }
            Section s = current;
            int bx = ZoneData.keyX(s.key) << 4, by = ZoneData.keyY(s.key) << 4, bz = ZoneData.keyZ(s.key) << 4;
            OreGenerator.Plan p = plan.get(s.dim);
            for (; index < 4096 && budget > 0; index++) {
                byte t = s.types[index];
                if (t != ZoneType.ORES_DEEP.id && t != ZoneType.ORES_SHALLOW.id && t != ZoneType.BREAKABLE_AND_RESET.id) continue;
                budget--;
                int x = bx + (index & 15), y = by + (index >> 8), z = bz + (index >> 4 & 15);
                if (nearPlayer(players, s.world, x, y, z)) {
                    skipped++;
                    continue;
                }
                BlockData target;
                if (t == ZoneType.BREAKABLE_AND_RESET.id) {
                    target = snapshot.get(s.dim, OreGenerator.pack(x, y, z));
                    if (target == null) target = data(Material.AIR);
                } else if (lavaSafe(p, players, s.world, x, y, z)) {
                    target = data(generator.resolve(p, s.dim, ZoneType.byId(t), x, y, z));
                } else {
                    // Lava next to a player's untouched air pocket would pour onto them: keep it solid.
                    target = data(generator.resolveSolid(p, s.dim, ZoneType.byId(t), x, y, z));
                }
                Block b = s.world.getBlockAt(x, y, z);
                if (!b.getBlockData().equals(target)) {
                    b.setBlockData(target, false);
                    changed++;
                }
            }
            if (index >= 4096) current = null;
        }
    }

    private boolean nearPlayer(List<Player> players, World w, int x, int y, int z) {
        for (Player p : players) {
            Location l = p.getLocation();
            if (l.getWorld() != w) continue;
            int px = l.getBlockX(), py = l.getBlockY(), pz = l.getBlockZ();
            if (Math.abs(px - x) <= pocket && Math.abs(pz - z) <= pocket && y >= py - pocket && y <= py + 1 + pocket) return true;
        }
        return false;
    }

    /** True unless this block is planned lava and one of its neighbours sits in a player's pocket. */
    private boolean lavaSafe(OreGenerator.Plan plan, List<Player> players, World w, int x, int y, int z) {
        if (!generator.isLava(plan, x, y, z)) return true;
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] d : dirs) if (nearPlayer(players, w, x + d[0], y + d[1], z + d[2])) return false;
        return true;
    }

    private BlockData data(Material m) {
        return dataCache.computeIfAbsent(m, Material::createBlockData);
    }

    private void finish() {
        long ms = System.currentTimeMillis() - startedAt;
        log.info("Zone refresh done: " + changed + " blocks changed, " + skipped + " skipped near players, " + ms + " ms");
        Bukkit.broadcast(MM.deserialize("<green>矿区已刷新</green>"));
        queue = null;
        plan = null;
        warned = false;
        nextAt = System.currentTimeMillis() + periodMs;
    }
}
