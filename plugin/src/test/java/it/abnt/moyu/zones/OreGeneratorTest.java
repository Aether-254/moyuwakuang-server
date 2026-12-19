package it.abnt.moyu.zones;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OreGeneratorTest {
    private static final String NETHER = "minecraft:the_nether";
    private static final String OVER = "minecraft:overworld";

    private static OreGenerator generator(double lakes) throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString("""
                "minecraft:overworld":
                  transition: 4
                  shallow: { fill: { STONE: 1 }, ores: { iron: { block: IRON_ORE, per-section: 6, vein: 9 } } }
                  deep: { fill: { DEEPSLATE: 1 }, ores: { iron: { block: DEEPSLATE_IRON_ORE, per-section: 6, vein: 9 } } }
                "minecraft:the_nether":
                  transition: 3
                  shallow:
                    fill: { BASALT: 55, BLACKSTONE: 45 }
                    ores: { quartz: { block: NETHER_QUARTZ_ORE, per-section: 4, vein: 14 } }
                    lava-lakes: { per-section: %s, radius: [2, 4] }
                  deep:
                    fill: { POLISHED_BASALT: 45, SOUL_SOIL: 30, BLACKSTONE: 25 }
                    ores: { debris: { block: ANCIENT_DEBRIS, per-section: 1, vein: 2 } }
                    lava-lakes: { per-section: %s, radius: [2, 4] }
                """.formatted(lakes, lakes));
        return new OreGenerator(y, m -> true);
    }

    private static void fill(ZoneData z, String dim, ZoneType t, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++)
            for (int y = y0; y <= y1; y++)
                for (int zz = z0; zz <= z1; zz++) z.set(dim, x, y, zz, t.id);
    }

    private static boolean ore(ZoneType t) {
        return t == ZoneType.ORES_DEEP || t == ZoneType.ORES_SHALLOW;
    }

    @Test
    void lavaLakesNeverTouchAnythingOutsideTheOreZones() throws Exception {
        ZoneData z = new ZoneData();
        fill(z, NETHER, ZoneType.ORES_SHALLOW, 0, 0, 0, 47, 31, 47);
        fill(z, NETHER, ZoneType.ORES_DEEP, 0, -32, 0, 47, -1, 47);
        // A tunnel of reset air and a slab of env cutting through the ore volume.
        fill(z, NETHER, ZoneType.BREAKABLE_AND_RESET, 10, 5, 0, 12, 7, 47);
        fill(z, NETHER, ZoneType.ENV, 30, -10, 0, 31, 20, 47);
        OreGenerator g = generator(8);
        g.computeBoundaries(z);
        int lava = 0;
        for (long seed = 0; seed < 20; seed++) {
            OreGenerator.Plan plan = g.plan(z, NETHER, new Random(seed));
            for (int x = -1; x <= 48; x++)
                for (int y = -33; y <= 32; y++)
                    for (int zz = -1; zz <= 48; zz++) {
                        if (!g.isLava(plan, x, y, zz)) continue;
                        lava++;
                        assertTrue(ore(z.get(NETHER, x, y, zz)), "lava outside ore zone");
                        for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                            ZoneType nt = z.get(NETHER, x + d[0], y + d[1], zz + d[2]);
                            assertTrue(ore(nt), "lava at " + x + "," + y + "," + zz + " touches " + nt);
                        }
                    }
        }
        assertTrue(lava > 0, "expected some lakes");
    }

    @Test
    void oreBlocksResolveToSolidBlocksNeverAir() throws Exception {
        ZoneData z = new ZoneData();
        fill(z, NETHER, ZoneType.ORES_SHALLOW, 0, 0, 0, 31, 15, 31);
        OreGenerator g = generator(4);
        g.computeBoundaries(z);
        OreGenerator.Plan plan = g.plan(z, NETHER, new Random(1));
        Set<Material> seen = new HashSet<>();
        for (int x = 0; x < 32; x++)
            for (int y = 0; y < 16; y++)
                for (int zz = 0; zz < 32; zz++) {
                    Material m = g.resolve(plan, NETHER, ZoneType.ORES_SHALLOW, x, y, zz);
                    assertFalse(m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR, "air at " + x + "," + y + "," + zz);
                    seen.add(m);
                    assertNotEquals(Material.LAVA, g.resolveSolid(plan, NETHER, ZoneType.ORES_SHALLOW, x, y, zz));
                }
        assertTrue(seen.contains(Material.BASALT) && seen.contains(Material.BLACKSTONE) && seen.contains(Material.NETHER_QUARTZ_ORE), seen.toString());
    }

    @Test
    void layersBlendOnlyNearTheirBoundary() throws Exception {
        ZoneData z = new ZoneData();
        fill(z, OVER, ZoneType.ORES_SHALLOW, 0, 0, 0, 31, 15, 15);
        fill(z, OVER, ZoneType.ORES_DEEP, 0, -16, 0, 31, -1, 15);
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString("""
                "minecraft:overworld":
                  transition: 4
                  shallow: { fill: { STONE: 1 } }
                  deep: { fill: { DEEPSLATE: 1 } }
                """);
        OreGenerator g = new OreGenerator(y, m -> true);
        g.computeBoundaries(z);
        OreGenerator.Plan plan = g.plan(z, OVER, new Random(7));
        int deepAtBoundary = 0, deepFarAway = 0, n = 0;
        for (int x = 0; x < 32; x++)
            for (int zz = 0; zz < 16; zz++) {
                n++;
                if (g.resolve(plan, OVER, ZoneType.ORES_SHALLOW, x, 0, zz) == Material.DEEPSLATE) deepAtBoundary++;
                if (g.resolve(plan, OVER, ZoneType.ORES_SHALLOW, x, 10, zz) == Material.DEEPSLATE) deepFarAway++;
            }
        // About half at the contact layer, none beyond the transition width.
        assertTrue(deepAtBoundary > n / 4 && deepAtBoundary < n * 3 / 4, "boundary mix " + deepAtBoundary + "/" + n);
        assertEquals(0, deepFarAway);
    }

    @Test
    void oresSwapToTheTwinThatMatchesTheirSide() {
        assertEquals(Material.DEEPSLATE_IRON_ORE, OreGenerator.variant(Material.IRON_ORE, true));
        assertEquals(Material.IRON_ORE, OreGenerator.variant(Material.DEEPSLATE_IRON_ORE, false));
        assertEquals(Material.NETHER_QUARTZ_ORE, OreGenerator.variant(Material.NETHER_QUARTZ_ORE, true));
        assertEquals(Material.ANCIENT_DEBRIS, OreGenerator.variant(Material.ANCIENT_DEBRIS, false));
    }
}
