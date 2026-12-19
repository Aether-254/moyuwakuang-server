package it.abnt.moyu.zones;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Zone markings painted with the Moyu Zones mod, read from {@code <main world>/moyu/zones.dat}.
 * Dimensions are matched by world key (minecraft:overworld → world, minecraft:the_nether → world_nether).
 * When the file is missing, zones are off and the old per-block ore regrowth stays in charge.
 */
public final class ZoneMap {
    private final Path file;
    private final Logger log;
    private ZoneData data = new ZoneData();
    private boolean enabled;

    public ZoneMap(Path file, Logger log) {
        this.file = file;
        this.log = log;
    }

    public boolean load() {
        if (!file.toFile().exists()) {
            enabled = false;
            data = new ZoneData();
            log.warning("No zones file at " + file + " — zones are OFF (everything breakable, old ore regrowth).");
            return false;
        }
        try {
            try (var in = java.nio.file.Files.newInputStream(file)) {
                data = ZoneData.read(in);
            }
            enabled = true;
            StringBuilder b = new StringBuilder("Zones loaded from " + file + ":");
            for (ZoneType t : ZoneType.values()) if (t != ZoneType.ENV) b.append(' ').append(t.key).append('=').append(data.count(t));
            log.info(b.toString());
            for (String dim : data.all().keySet()) {
                if (world(dim) == null) log.warning("Zones mention dimension " + dim + " but no loaded world has that key");
            }
            return true;
        } catch (IOException e) {
            // A broken file must not silently turn the whole map into breakable terrain or into nothing.
            throw new IllegalStateException("Zones file " + file + " is unreadable", e);
        }
    }

    public boolean enabled() {
        return enabled;
    }

    public Path file() {
        return file;
    }

    public ZoneType type(Block b) {
        return type(b.getWorld(), b.getX(), b.getY(), b.getZ());
    }

    public ZoneType type(World w, int x, int y, int z) {
        if (!enabled) return ZoneType.ENV;
        return data.get(w.getKey().toString(), x, y, z);
    }

    public Map<String, Map<Long, byte[]>> all() {
        return data.all();
    }

    public static World world(String dim) {
        for (World w : Bukkit.getWorlds()) if (w.getKey().toString().equals(dim)) return w;
        return null;
    }
}
