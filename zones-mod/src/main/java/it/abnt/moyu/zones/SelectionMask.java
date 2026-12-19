package it.abnt.moyu.zones;

import java.util.*;

/** A streamed selection uses one section key plus 64 mask words, not one object per voxel. */
public final class SelectionMask {
    public static final int WORDS = 65, SECTIONS_PER_PACKET = 40;
    @FunctionalInterface public interface Contains { boolean test(int x, int y, int z); }
    private final ZoneJobs.Bounds bounds;
    private final Contains selected;
    private final PrimitiveIterator.OfLong keys;
    private boolean done;
    public SelectionMask(ZoneJobs.Bounds bounds, Contains selected) { this(bounds, selected, boxes(bounds)); }
    public SelectionMask(ZoneJobs.Bounds bounds, Contains selected, PrimitiveIterator.OfLong keys) {
        this.bounds = bounds; this.selected = selected; this.keys = keys;
    }
    public boolean done() { return done; }
    public long[] read(long deadline) {
        long[] packet = new long[WORDS * SECTIONS_PER_PACKET];
        int used = 0;
        do {
            if (!keys.hasNext()) { done = true; break; }
            long key = keys.nextLong();
            int x0 = ZoneData.keyX(key) << 4, y0 = ZoneData.keyY(key) << 4, z0 = ZoneData.keyZ(key) << 4;
            if (x0 > bounds.maxX() || x0 + 15 < bounds.minX() || y0 > bounds.maxY() || y0 + 15 < bounds.minY()
                    || z0 > bounds.maxZ() || z0 + 15 < bounds.minZ()) continue;
            boolean nonempty = false;
            packet[used] = key;
            for (int cell = 0; cell < 4096; cell++) {
                int x = x0 + (cell & 15), y = y0 + (cell >> 8), z = z0 + ((cell >> 4) & 15);
                if (bounds.contains(x, y, z) && selected.test(x, y, z)) {
                    packet[used + 1 + (cell >> 6)] |= 1L << (cell & 63); nonempty = true;
                }
            }
            if (nonempty) used += WORDS;
        } while (used < packet.length && System.nanoTime() < deadline);
        if (!keys.hasNext()) done = true;
        return Arrays.copyOf(packet, used);
    }
    private static PrimitiveIterator.OfLong boxes(ZoneJobs.Bounds bounds) {
        return new PrimitiveIterator.OfLong() {
            int x = bounds.minX() >> 4, y = bounds.minY() >> 4, z = bounds.minZ() >> 4;
            boolean available = true;
            public boolean hasNext() { return available; }
            public long nextLong() {
                if (!available) throw new NoSuchElementException();
                long key = ZoneData.key(x, y, z);
                if (++x > (bounds.maxX() >> 4)) {
                    x = bounds.minX() >> 4;
                    if (++z > (bounds.maxZ() >> 4)) { z = bounds.minZ() >> 4; if (++y > (bounds.maxY() >> 4)) available = false; }
                }
                return key;
            }
        };
    }
}
