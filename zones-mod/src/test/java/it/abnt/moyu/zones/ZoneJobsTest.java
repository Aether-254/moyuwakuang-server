package it.abnt.moyu.zones;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ZoneJobsTest {
    final ZoneData data = new ZoneData();
    final UUID owner = UUID.randomUUID();
    final String dim = "minecraft:overworld";
    ZoneJobs.Patch patch;
    String message;
    boolean accepted;
    final ZoneJobs jobs = new ZoneJobs(data, new ZoneJobs.Host() {
        public boolean valid(UUID who, String dimension) { return true; }
        public void progress(UUID who, int request, String text, boolean cancel) {}
        public void receipt(UUID who, int request, boolean ok, int count, String text) { accepted = ok; message = text; }
        public void sync(String dimension, Set<Long> sections) {}
    });
    final ZoneJobs.World world = new ZoneJobs.World() {
        public boolean loaded(int x, int z) { return x >= -32 && x <= 79 && z >= -32 && z <= 79; }
        public boolean air(int x, int y, int z) { return true; }
    };
    void finish() { for (int i = 0; jobs.busy() && i < 20000; i++) jobs.tick(); assertFalse(jobs.busy()); assertTrue(accepted, message); }
    @Test void fillsPastOldFiftyThousandLimitWithinInclusiveBounds() {
        jobs.fill(owner, 1, dim, world, new ZoneJobs.Bounds(0, 0, 0, 64, 15, 64), 1, 1, 1, (byte)1, true, p -> patch = p);
        finish(); assertEquals(67600, data.count(ZoneType.BREAKABLE_AND_RESET));
        assertEquals(ZoneType.ENV, data.get(dim, 65, 1, 1));
    }
    @Test void belowYIncludesTheBoundaryAndPreservesEveryExistingType() {
        for (int x = 1; x <= 4; x++) data.set(dim, x, 0, 0, (byte)x);
        jobs.fill(owner, 2, dim, world, new ZoneJobs.Bounds(0, -2, 0, 4, 0, 0), 0, 0, 0, (byte)(64 | 4), true, p -> patch = p);
        finish();
        for (int x = 1; x <= 4; x++) assertEquals((byte)x, data.get(dim, x, 0, 0).id);
        assertEquals(11, patch.count()); assertEquals(ZoneType.ENV, data.get(dim, 0, 1, 0));
    }
    @Test void cancellingScanDoesNotLeavePartialChanges() {
        jobs.fill(owner, 3, dim, world, new ZoneJobs.Bounds(0, 0, 0, 64, 63, 64), 0, 0, 0, (byte)1, true, p -> fail());
        jobs.tick(); assertTrue(jobs.cancel(owner)); assertEquals(0, data.count(ZoneType.BREAKABLE_AND_RESET));
        assertFalse(accepted); assertFalse(jobs.busy());
    }
    @Test void undoRedoPreserveUnrelatedCellsInTheSameSection() {
        jobs.fill(owner, 4, dim, world, new ZoneJobs.Bounds(0, 0, 0, 1, 1, 1), 0, 0, 0, (byte)3, true, p -> patch = p);
        finish(); data.set(dim, 5, 5, 5, (byte)2);
        jobs.restore(owner, 5, patch, false, () -> {}, () -> fail()); finish();
        assertEquals(0, data.count(ZoneType.ORES_DEEP)); assertEquals(1, data.count(ZoneType.BREAKABLE));
        jobs.restore(owner, 6, patch, true, () -> {}, () -> fail()); finish();
        assertEquals(8, data.count(ZoneType.ORES_DEEP)); assertEquals(1, data.count(ZoneType.BREAKABLE));
    }
    @Test void unloadedBoundaryStopsWithoutLoadingMoreChunks() {
        jobs.fill(owner, 7, dim, world, new ZoneJobs.Bounds(78, 0, 0, 100, 0, 0), 78, 0, 0, (byte)1, true, p -> patch = p);
        finish(); assertEquals(2, patch.count()); assertTrue(message.contains("未加载"));
    }
    @Test void onlyEmptyModeNeverOverwritesAndRemovalStillMatchesSelectedType() {
        for (byte old = 0; old <= 4; old++) {
            assertEquals(old == 0 ? 3 : old, ZoneJobs.next(old, (byte)67, true));
            assertEquals(old == 3 ? 0 : old, ZoneJobs.next(old, (byte)3, false));
        }
        assertThrows(IllegalArgumentException.class, () -> ZoneJobs.type((byte)72));
    }
}
