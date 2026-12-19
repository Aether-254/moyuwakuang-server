package it.abnt.moyu.zones;

// Keep identical to zones-mod/src/main/java/it/abnt/moyu/zones/ZoneData.java (shared file format).

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Zone types for every block, per dimension, stored in 16x16x16 sections of one byte per block.
 * Pure Java on purpose: the Paper plugin carries an identical reader for the same file.
 *
 * <p>File format (gzip): int magic 'MOYZ', int version 1, int dimensionCount, then per dimension
 * UTF id, int sectionCount, then per section int sx, int sy, int sz and 4096 bytes indexed
 * {@code (y & 15) << 8 | (z & 15) << 4 | (x & 15)}.
 */
public final class ZoneData {
    public static final int MAGIC = 0x4D4F595A; // "MOYZ"
    public static final int VERSION = 1;

    private final Map<String, Map<Long, byte[]>> dims = new HashMap<>();

    public static long key(int sx, int sy, int sz) {
        // Same packing as Minecraft's SectionPos.asLong: x 22 bits, z 22 bits, y 20 bits.
        return ((long) sx & 0x3FFFFFL) << 42 | ((long) sy & 0xFFFFFL) | ((long) sz & 0x3FFFFFL) << 20;
    }

    public static int keyX(long k) {
        return (int) (k << 0 >> 42);
    }

    public static int keyY(long k) {
        return (int) (k << 44 >> 44);
    }

    public static int keyZ(long k) {
        return (int) (k << 22 >> 42);
    }

    public static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }

    public Map<Long, byte[]> sections(String dim) {
        return dims.computeIfAbsent(dim, d -> new HashMap<>());
    }

    public Map<String, Map<Long, byte[]>> all() {
        return dims;
    }

    public ZoneType get(String dim, int x, int y, int z) {
        Map<Long, byte[]> m = dims.get(dim);
        if (m == null) return ZoneType.ENV;
        byte[] s = m.get(key(x >> 4, y >> 4, z >> 4));
        return s == null ? ZoneType.ENV : ZoneType.byId(s[index(x, y, z)]);
    }

    /** Sets one block and returns the previous type id. Drops sections that become empty. */
    public byte set(String dim, int x, int y, int z, byte type) {
        Map<Long, byte[]> m = sections(dim);
        long k = key(x >> 4, y >> 4, z >> 4);
        byte[] s = m.get(k);
        if (s == null) {
            if (type == 0) return 0;
            s = new byte[4096];
            m.put(k, s);
        }
        int i = index(x, y, z);
        byte old = s[i];
        s[i] = type;
        if (type == 0 && old != 0 && isEmpty(s)) m.remove(k);
        return old;
    }

    public void putSection(String dim, long key, byte[] data) {
        if (data != null && data.length != 4096) throw new IllegalArgumentException("Section must contain 4096 cells");
        if (data == null || isEmpty(data)) sections(dim).remove(key);
        else sections(dim).put(key, data.clone());
    }

    public byte[] section(String dim, long key) {
        Map<Long, byte[]> m = dims.get(dim);
        return m == null ? null : m.get(key);
    }

    public long count(ZoneType t) {
        long n = 0;
        for (Map<Long, byte[]> m : dims.values())
            for (byte[] s : m.values())
                for (byte b : s) if (b == t.id) n++;
        return n;
    }

    public void clear() {
        dims.clear();
    }

    private static boolean isEmpty(byte[] s) {
        for (byte b : s) if (b != 0) return false;
        return true;
    }

    // ---- file io -------------------------------------------------------------------------

    public void write(OutputStream raw) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            int nonEmpty = 0;
            for (Map<Long, byte[]> m : dims.values()) if (!m.isEmpty()) nonEmpty++;
            out.writeInt(nonEmpty);
            for (Map.Entry<String, Map<Long, byte[]>> d : dims.entrySet()) {
                if (d.getValue().isEmpty()) continue;
                out.writeUTF(d.getKey());
                out.writeInt(d.getValue().size());
                for (Map.Entry<Long, byte[]> s : d.getValue().entrySet()) {
                    long k = s.getKey();
                    out.writeInt(keyX(k));
                    out.writeInt(keyY(k));
                    out.writeInt(keyZ(k));
                    out.write(s.getValue());
                }
            }
        }
    }

    public static ZoneData read(InputStream raw) throws IOException {
        ZoneData z = new ZoneData();
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
            if (in.readInt() != MAGIC) throw new IOException("not a zones file");
            int version = in.readInt();
            if (version != VERSION) throw new IOException("unsupported zones file version " + version);
            int dimsCount = in.readInt();
            for (int d = 0; d < dimsCount; d++) {
                String dim = in.readUTF();
                int n = in.readInt();
                Map<Long, byte[]> m = z.sections(dim);
                for (int i = 0; i < n; i++) {
                    int sx = in.readInt(), sy = in.readInt(), sz = in.readInt();
                    byte[] data = new byte[4096];
                    in.readFully(data);
                    m.put(key(sx, sy, sz), data);
                }
            }
        }
        return z;
    }

    /** Writes atomically: a crash mid-save leaves the previous file intact. */
    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try (OutputStream o = Files.newOutputStream(tmp)) {
            write(o);
        }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    public static ZoneData load(Path file) throws IOException {
        if (!Files.exists(file)) return new ZoneData();
        try (InputStream i = Files.newInputStream(file)) {
            return read(i);
        }
    }
}
