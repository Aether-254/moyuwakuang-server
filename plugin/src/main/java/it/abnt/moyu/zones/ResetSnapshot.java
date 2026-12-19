package it.abnt.moyu.zones;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * What every breakable_and_reset block looked like when the map was marked, so a refresh can put
 * it back (typically: tunnel air that players built in). Taken once from the shipped map; retake
 * with /moyu zones snapshot after editing the map.
 */
public final class ResetSnapshot {
    private static final int MAGIC = 0x4D4F5953; // "MOYS"

    private final Path file;
    private final Map<String, Map<Long, BlockData>> blocks = new HashMap<>();

    public ResetSnapshot(Path file) {
        this.file = file;
    }

    public boolean exists() {
        return Files.exists(file);
    }

    public BlockData get(String dim, long pos) {
        Map<Long, BlockData> m = blocks.get(dim);
        return m == null ? null : m.get(pos);
    }

    public int size() {
        int n = 0;
        for (Map<Long, BlockData> m : blocks.values()) n += m.size();
        return n;
    }

    /** Reads every reset block from the live world. Loads chunks; run at startup or on demand. */
    public void capture(ZoneMap zones) {
        blocks.clear();
        for (Map.Entry<String, Map<Long, byte[]>> d : zones.all().entrySet()) {
            World w = ZoneMap.world(d.getKey());
            if (w == null) continue;
            Map<Long, BlockData> out = new HashMap<>();
            for (Map.Entry<Long, byte[]> s : d.getValue().entrySet()) {
                long k = s.getKey();
                int bx = ZoneData.keyX(k) << 4, by = ZoneData.keyY(k) << 4, bz = ZoneData.keyZ(k) << 4;
                byte[] arr = s.getValue();
                for (int i = 0; i < 4096; i++) {
                    if (arr[i] != ZoneType.BREAKABLE_AND_RESET.id) continue;
                    int x = bx + (i & 15), y = by + (i >> 8), z = bz + (i >> 4 & 15);
                    out.put(OreGenerator.pack(x, y, z), w.getBlockAt(x, y, z).getBlockData());
                }
            }
            blocks.put(d.getKey(), out);
        }
    }

    public void save() throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(blocks.size());
            for (Map.Entry<String, Map<Long, BlockData>> d : blocks.entrySet()) {
                out.writeUTF(d.getKey());
                Map<String, Integer> index = new HashMap<>();
                List<String> palette = new ArrayList<>();
                for (BlockData b : d.getValue().values()) {
                    index.computeIfAbsent(b.getAsString(), s -> {
                        palette.add(s);
                        return palette.size() - 1;
                    });
                }
                out.writeInt(palette.size());
                for (String s : palette) out.writeUTF(s);
                out.writeInt(d.getValue().size());
                for (Map.Entry<Long, BlockData> e : d.getValue().entrySet()) {
                    out.writeLong(e.getKey());
                    out.writeInt(index.get(e.getValue().getAsString()));
                }
            }
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    public void load() throws IOException {
        blocks.clear();
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC) throw new IOException("not a reset snapshot");
            int dims = in.readInt();
            for (int d = 0; d < dims; d++) {
                String dim = in.readUTF();
                int n = in.readInt();
                BlockData[] palette = new BlockData[n];
                for (int i = 0; i < n; i++) palette[i] = Bukkit.createBlockData(in.readUTF());
                int count = in.readInt();
                Map<Long, BlockData> m = new HashMap<>(count * 2);
                for (int i = 0; i < count; i++) m.put(in.readLong(), palette[in.readInt()]);
                blocks.put(dim, m);
            }
        }
    }
}
