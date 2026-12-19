package it.abnt.moyu.zones;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZoneDataTest {
    @Test
    void roundTripsThroughTheFileFormat() throws Exception {
        ZoneData z = new ZoneData();
        z.set("minecraft:overworld", 10, 40, -3, ZoneType.ORES_DEEP.id);
        z.set("minecraft:overworld", -17, -64, 5000, ZoneType.BREAKABLE_AND_RESET.id);
        z.set("minecraft:the_nether", 0, 100, 0, ZoneType.BREAKABLE.id);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        z.write(out);
        ZoneData back = ZoneData.read(new ByteArrayInputStream(out.toByteArray()));
        assertEquals(ZoneType.ORES_DEEP, back.get("minecraft:overworld", 10, 40, -3));
        assertEquals(ZoneType.BREAKABLE_AND_RESET, back.get("minecraft:overworld", -17, -64, 5000));
        assertEquals(ZoneType.BREAKABLE, back.get("minecraft:the_nether", 0, 100, 0));
        assertEquals(ZoneType.ENV, back.get("minecraft:overworld", 11, 40, -3));
    }

    @Test
    void clearingTheLastBlockDropsTheSection() {
        ZoneData z = new ZoneData();
        z.set("d", 1, 2, 3, ZoneType.ORES_SHALLOW.id);
        z.set("d", 1, 2, 3, (byte) 0);
        assertNull(z.section("d", ZoneData.key(0, 0, 0)));
    }

    @Test
    void sectionKeysRoundTripNegativeCoordinates() {
        for (int[] c : new int[][]{{0, 0, 0}, {-1, -4, -1}, {1875000, 19, -1875000}, {-2, 7, 3}}) {
            long k = ZoneData.key(c[0], c[1], c[2]);
            assertEquals(c[0], ZoneData.keyX(k));
            assertEquals(c[1], ZoneData.keyY(k));
            assertEquals(c[2], ZoneData.keyZ(k));
        }
    }

    @Test
    void blockPackingMatchesMinecraftBlockPos() {
        // BlockPos.asLong(1, 2, 3) and (-1, -64, -1) in vanilla 1.21.
        assertEquals((1L << 38) | 2L | (3L << 12), OreGenerator.pack(1, 2, 3));
        assertEquals(OreGenerator.pack(-1, -64, -1), ((0x3FFFFFFL) << 38) | (0xFC0L) | (0x3FFFFFFL << 12));
    }

    /** The mod writes the file and the plugin reads it, so the two copies must never drift. */
    @Test
    void pluginAndModShareTheSameFormatCode() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("zones-mod"))) root = root.getParent();
        assertTrue(root != null, "zones-mod not found");
        for (String f : new String[]{"ZoneData.java", "ZoneType.java"}) {
            String mod = Files.readString(root.resolve("zones-mod/src/main/java/it/abnt/moyu/zones/" + f));
            String plugin = Files.readString(root.resolve("plugin/src/main/java/it/abnt/moyu/zones/" + f));
            assertEquals(strip(mod), strip(plugin), f + " differs between zones-mod and plugin");
        }
    }

    private static String strip(String s) {
        return s.replace("\r\n", "\n").replaceAll("\n\n// Keep identical to[^\n]*", "").trim();
    }
}
