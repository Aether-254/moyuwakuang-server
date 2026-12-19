package it.abnt.moyu.zones;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Builds fresh terrain for ore zones, per dimension and per layer (shallow / deep):
 * <ul>
 *   <li>fill: weighted base blocks laid out in noise patches (e.g. basalt + blackstone),</li>
 *   <li>ores: vanilla-like veins, a fractional number of attempts per 16x16x16 section,</li>
 *   <li>lava lakes: half-filled ellipsoid pockets, only where the lake and a 1-block shell fit inside one layer,</li>
 *   <li>transition: within {@code transition} blocks of a shallow/deep boundary the two layers dither into
 *       each other, 50/50 at the boundary fading to the pure layer. Ores follow the block's final side, so
 *       an iron vein crossing into deepslate turns into deepslate iron.</li>
 * </ul>
 */
public final class OreGenerator {
    public record Fill(Material block, int weight) {}

    public record Ore(String key, Material block, double perSection, int vein) {}

    public record Lakes(double perSection, int radiusMin, int radiusMax) {}

    public record Layer(List<Fill> fill, int fillTotal, List<Ore> ores, Lakes lakes) {}

    public record Dim(Layer shallow, Layer deep, int transition, int patch) {
        Layer layer(ZoneType t) {
            return t == ZoneType.ORES_DEEP ? deep : shallow;
        }
    }

    /** One refresh's random decisions for one dimension. */
    public static final class Plan {
        final long seed;
        final Map<Long, Material> overrides = new HashMap<>();

        Plan(long seed) {
            this.seed = seed;
        }
    }

    private static final int[][] DIRS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /**
     * Fill patches and the transition dither never change between refreshes, so a refresh only rewrites
     * mined blocks, old/new ore veins and lava lakes instead of millions of re-rolled base blocks.
     */
    private static final long TERRAIN_SEED = 0x6D6F79755A6F6E65L;

    private final Map<String, Dim> dims = new HashMap<>();
    private final Dim fallback;
    /** Distance (1..transition) to the other layer, per dimension. Static per zones file, so computed once. */
    private final Map<String, Map<Long, Byte>> boundary = new HashMap<>();

    /** Checks config block names. Material::isBlock needs a running server, so tests pass their own. */
    private final java.util.function.Predicate<Material> isBlock;

    public OreGenerator(ConfigurationSection section) {
        this(section, Material::isBlock);
    }

    public OreGenerator(ConfigurationSection section, java.util.function.Predicate<Material> isBlock) {
        this.isBlock = isBlock;
        Dim def = null;
        if (section != null) {
            for (String dim : section.getKeys(false)) {
                Dim d = dim(section.getConfigurationSection(dim));
                dims.put(dim, d);
                if (dim.equals("minecraft:overworld")) def = d;
            }
        }
        fallback = def != null ? def : new Dim(
                new Layer(List.of(new Fill(Material.STONE, 1)), 1, List.of(), new Lakes(0, 2, 3)),
                new Layer(List.of(new Fill(Material.DEEPSLATE, 1)), 1, List.of(), new Lakes(0, 2, 3)), 4, 6);
    }

    public Dim dim(String key) {
        return dims.getOrDefault(key, fallback);
    }

    private Dim dim(ConfigurationSection s) {
        int transition = clamp(s.getInt("transition", 4), 0, 16, "transition");
        int patch = clamp(s.getInt("patch-size", 6), 1, 64, "patch-size");
        return new Dim(layer(s.getConfigurationSection("shallow"), Material.STONE),
                layer(s.getConfigurationSection("deep"), Material.DEEPSLATE), transition, patch);
    }

    private Layer layer(ConfigurationSection s, Material fallbackBase) {
        if (s == null) return new Layer(List.of(new Fill(fallbackBase, 1)), 1, List.of(), new Lakes(0, 2, 3));
        List<Fill> fill = new ArrayList<>();
        ConfigurationSection fs = s.getConfigurationSection("fill");
        if (fs != null) {
            for (String name : fs.getKeys(false)) fill.add(new Fill(block(name), clamp(fs.getInt(name), 1, 10000, "fill weight")));
        }
        if (fill.isEmpty()) fill.add(new Fill(block(s.getString("base", fallbackBase.name())), 1));
        int total = fill.stream().mapToInt(Fill::weight).sum();

        List<Ore> ores = new ArrayList<>();
        ConfigurationSection os = s.getConfigurationSection("ores");
        if (os != null) {
            for (String key : os.getKeys(false)) {
                ConfigurationSection o = os.getConfigurationSection(key);
                double rate = o.getDouble("per-section");
                int vein = o.getInt("vein", 8);
                if (rate < 0 || rate > 64 || vein < 1 || vein > 64) throw new IllegalArgumentException("ore " + key + " rate/vein out of range");
                ores.add(new Ore(key, block(o.getString("block", "")), rate, vein));
            }
        }
        ConfigurationSection ls = s.getConfigurationSection("lava-lakes");
        Lakes lakes = new Lakes(0, 2, 3);
        if (ls != null) {
            List<Integer> r = ls.getIntegerList("radius");
            int rmin = r.isEmpty() ? 2 : r.get(0), rmax = r.size() < 2 ? rmin + 1 : r.get(1);
            double rate = ls.getDouble("per-section", 0);
            if (rate < 0 || rate > 8 || rmin < 1 || rmax < rmin || rmax > 12) throw new IllegalArgumentException("bad lava-lakes settings");
            lakes = new Lakes(rate, rmin, rmax);
        }
        return new Layer(List.copyOf(fill), total, List.copyOf(ores), lakes);
    }

    private Material block(String name) {
        Material m = Material.matchMaterial(name == null ? "" : name);
        if (m == null || !isBlock.test(m)) throw new IllegalArgumentException("unknown block " + name);
        return m;
    }

    private static int clamp(int v, int min, int max, String what) {
        if (v < min || v > max) throw new IllegalArgumentException(what + " must be " + min + ".." + max);
        return v;
    }

    // ---- static analysis of the zones ---------------------------------------------------

    private static boolean isOre(ZoneType t) {
        return t == ZoneType.ORES_DEEP || t == ZoneType.ORES_SHALLOW;
    }

    private static ZoneType other(ZoneType t) {
        return t == ZoneType.ORES_DEEP ? ZoneType.ORES_SHALLOW : ZoneType.ORES_DEEP;
    }

    /** Multi-source BFS from every shallow/deep contact, out to the dimension's transition width. */
    public void computeBoundaries(ZoneData data) {
        boundary.clear();
        for (Map.Entry<String, Map<Long, byte[]>> d : data.all().entrySet()) {
            String dim = d.getKey();
            int width = dim(dim).transition();
            Map<Long, Byte> dist = new HashMap<>();
            boundary.put(dim, dist);
            if (width == 0) continue;
            ArrayDeque<long[]> queue = new ArrayDeque<>();
            for (Map.Entry<Long, byte[]> s : d.getValue().entrySet()) {
                long k = s.getKey();
                int bx = ZoneData.keyX(k) << 4, by = ZoneData.keyY(k) << 4, bz = ZoneData.keyZ(k) << 4;
                byte[] arr = s.getValue();
                for (int i = 0; i < 4096; i++) {
                    ZoneType t = ZoneType.byId(arr[i]);
                    if (!isOre(t)) continue;
                    int x = bx + (i & 15), y = by + (i >> 8), z = bz + (i >> 4 & 15);
                    for (int[] dir : DIRS) {
                        if (data.get(dim, x + dir[0], y + dir[1], z + dir[2]) == other(t)) {
                            long p = pack(x, y, z);
                            if (dist.putIfAbsent(p, (byte) 1) == null) queue.add(new long[]{x, y, z, 1});
                            break;
                        }
                    }
                }
            }
            while (!queue.isEmpty()) {
                long[] q = queue.poll();
                if (q[3] >= width) continue;
                int x = (int) q[0], y = (int) q[1], z = (int) q[2];
                ZoneType t = data.get(dim, x, y, z);
                for (int[] dir : DIRS) {
                    int nx = x + dir[0], ny = y + dir[1], nz = z + dir[2];
                    if (data.get(dim, nx, ny, nz) != t) continue;
                    long p = pack(nx, ny, nz);
                    if (dist.putIfAbsent(p, (byte) (q[3] + 1)) == null) queue.add(new long[]{nx, ny, nz, q[3] + 1});
                }
            }
        }
    }

    // ---- per-refresh planning ------------------------------------------------------------

    public Plan plan(ZoneData data, String dim, Random rnd) {
        Plan plan = new Plan(rnd.nextLong());
        Dim cfg = dim(dim);
        Map<Long, byte[]> sections = data.all().getOrDefault(dim, Map.of());
        for (Map.Entry<Long, byte[]> e : sections.entrySet()) {
            long k = e.getKey();
            int bx = ZoneData.keyX(k) << 4, by = ZoneData.keyY(k) << 4, bz = ZoneData.keyZ(k) << 4;
            for (ZoneType t : new ZoneType[]{ZoneType.ORES_SHALLOW, ZoneType.ORES_DEEP}) {
                if (!contains(e.getValue(), t.id)) continue;
                Layer layer = cfg.layer(t);
                for (Ore ore : layer.ores()) {
                    int attempts = attempts(ore.perSection(), rnd);
                    for (int a = 0; a < attempts; a++) {
                        int cx = bx + rnd.nextInt(16), cy = by + rnd.nextInt(16), cz = bz + rnd.nextInt(16);
                        if (data.get(dim, cx, cy, cz) != t) continue;
                        vein(data, dim, t, cx, cy, cz, ore, rnd, plan.overrides);
                    }
                }
                int lakes = attempts(layer.lakes().perSection(), rnd);
                for (int a = 0; a < lakes; a++) {
                    lake(data, dim, t, bx + rnd.nextInt(16), by + rnd.nextInt(16), bz + rnd.nextInt(16), layer.lakes(), rnd, plan.overrides);
                }
            }
        }
        return plan;
    }

    private static int attempts(double rate, Random rnd) {
        return (int) rate + (rnd.nextDouble() < rate % 1 ? 1 : 0);
    }

    private static void vein(ZoneData data, String dim, ZoneType t, int cx, int cy, int cz, Ore ore, Random rnd, Map<Long, Material> out) {
        List<int[]> blob = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        blob.add(new int[]{cx, cy, cz});
        seen.add(pack(cx, cy, cz));
        int tries = 0;
        while (blob.size() < ore.vein() && tries++ < ore.vein() * 8) {
            int[] from = blob.get(rnd.nextInt(blob.size()));
            int[] d = DIRS[rnd.nextInt(6)];
            int nx = from[0] + d[0], ny = from[1] + d[1], nz = from[2] + d[2];
            if (seen.add(pack(nx, ny, nz)) && isOre(data.get(dim, nx, ny, nz))) blob.add(new int[]{nx, ny, nz});
        }
        for (int[] b : blob) {
            long p = pack(b[0], b[1], b[2]);
            if (out.get(p) != Material.LAVA) out.put(p, ore.block());
        }
    }

    /**
     * A solid lava ellipsoid. It must never touch anything outside the ore zones (env, tunnel air,
     * breakable areas), so it is only placed when the lake plus a 1-block shell lie entirely inside ore
     * zones, deep or shallow. The shell is always rewritten as solid fill or ore, so the lava touches no air.
     */
    private static void lake(ZoneData data, String dim, ZoneType t, int cx, int cy, int cz, Lakes cfg, Random rnd, Map<Long, Material> out) {
        int rx = cfg.radiusMin() + rnd.nextInt(cfg.radiusMax() - cfg.radiusMin() + 1);
        int rz = cfg.radiusMin() + rnd.nextInt(cfg.radiusMax() - cfg.radiusMin() + 1);
        int ry = Math.max(1, Math.min(rx, rz) / 2 + 1);
        for (int x = -rx - 1; x <= rx + 1; x++)
            for (int y = -ry - 1; y <= ry + 1; y++)
                for (int z = -rz - 1; z <= rz + 1; z++) {
                    if (inside(x, y, z, rx + 1, ry + 1, rz + 1) && !isOre(data.get(dim, cx + x, cy + y, cz + z))) return;
                }
        for (int x = -rx; x <= rx; x++)
            for (int y = -ry; y <= ry; y++)
                for (int z = -rz; z <= rz; z++) {
                    if (!inside(x, y, z, rx, ry, rz)) continue;
                    out.put(pack(cx + x, cy + y, cz + z), Material.LAVA);
                }
    }

    private static boolean inside(int x, int y, int z, int rx, int ry, int rz) {
        double a = (double) x / rx, b = (double) y / ry, c = (double) z / rz;
        return a * a + b * b + c * c <= 1.0;
    }

    // ---- resolving one block -------------------------------------------------------------

    /** The block an ore-zone position becomes in this refresh. */
    public Material resolve(Plan plan, String dim, ZoneType t, int x, int y, int z) {
        long p = pack(x, y, z);
        Material o = plan.overrides.get(p);
        if (o == Material.LAVA) return o;
        return solid(plan, dim, t, x, y, z, p, o);
    }

    /** Same as {@link #resolve} but never lava: used where lava would touch a player's air pocket. */
    public Material resolveSolid(Plan plan, String dim, ZoneType t, int x, int y, int z) {
        long p = pack(x, y, z);
        Material o = plan.overrides.get(p);
        return solid(plan, dim, t, x, y, z, p, o == Material.LAVA ? null : o);
    }

    public boolean isLava(Plan plan, int x, int y, int z) {
        return plan.overrides.get(pack(x, y, z)) == Material.LAVA;
    }

    private Material solid(Plan plan, String dim, ZoneType t, int x, int y, int z, long p, Material o) {
        Dim cfg = dim(dim);
        ZoneType side = t;
        Map<Long, Byte> dist = boundary.get(dim);
        Byte d = dist == null ? null : dist.get(p);
        if (d != null && cfg.transition() > 0) {
            double chance = 0.5 * (1.0 - (d - 1) / (double) cfg.transition());
            if (hash01(TERRAIN_SEED ^ 0x5DEECE66DL, x, y, z) < chance) side = other(t);
        }
        if (o != null) return variant(o, side == ZoneType.ORES_DEEP);
        Layer layer = cfg.layer(side);
        if (layer.fill().size() == 1) return layer.fill().getFirst().block();
        double n = noise(TERRAIN_SEED + side.id, x / (double) cfg.patch(), y / (double) cfg.patch(), z / (double) cfg.patch());
        int pick = (int) (n * layer.fillTotal());
        for (Fill f : layer.fill()) {
            pick -= f.weight();
            if (pick < 0) return f.block();
        }
        return layer.fill().getLast().block();
    }

    /** Swaps stone ores and deepslate ores to match the side; blocks without a twin are left alone. */
    static Material variant(Material ore, boolean deep) {
        String n = ore.name();
        if (deep && !n.startsWith("DEEPSLATE_")) {
            Material m = Material.getMaterial("DEEPSLATE_" + n);
            return m != null ? m : ore;
        }
        if (!deep && n.startsWith("DEEPSLATE_") && n.endsWith("_ORE")) {
            Material m = Material.getMaterial(n.substring("DEEPSLATE_".length()));
            return m != null ? m : ore;
        }
        return ore;
    }

    private static boolean contains(byte[] s, byte id) {
        for (byte b : s) if (b == id) return true;
        return false;
    }

    // ---- noise ---------------------------------------------------------------------------

    static double hash01(long seed, int x, int y, int z) {
        long h = seed;
        h ^= x * 0x9E3779B97F4A7C15L;
        h = Long.rotateLeft(h, 23) ^ y * 0xC2B2AE3D27D4EB4FL;
        h = Long.rotateLeft(h, 29) ^ z * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (h >>> 11) * 0x1.0p-53;
    }

    /** Trilinear value noise in [0, 1), smoothed. Patches are about one unit across. */
    static double noise(long seed, double x, double y, double z) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y), z0 = (int) Math.floor(z);
        double fx = smooth(x - x0), fy = smooth(y - y0), fz = smooth(z - z0);
        double c000 = hash01(seed, x0, y0, z0), c100 = hash01(seed, x0 + 1, y0, z0);
        double c010 = hash01(seed, x0, y0 + 1, z0), c110 = hash01(seed, x0 + 1, y0 + 1, z0);
        double c001 = hash01(seed, x0, y0, z0 + 1), c101 = hash01(seed, x0 + 1, y0, z0 + 1);
        double c011 = hash01(seed, x0, y0 + 1, z0 + 1), c111 = hash01(seed, x0 + 1, y0 + 1, z0 + 1);
        double a = lerp(lerp(c000, c100, fx), lerp(c010, c110, fx), fy);
        double b = lerp(lerp(c001, c101, fx), lerp(c011, c111, fx), fy);
        return Math.min(0.999999, Math.max(0, lerp(a, b, fz)));
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** Same packing as BlockPos.asLong: x 26 bits, z 26 bits, y 12 bits. */
    public static long pack(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) y & 0xFFFL) | ((long) z & 0x3FFFFFFL) << 12;
    }
}
