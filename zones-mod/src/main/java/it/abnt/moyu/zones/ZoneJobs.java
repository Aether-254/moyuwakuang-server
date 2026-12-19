package it.abnt.moyu.zones;

import java.util.*;

/** Tick-budgeted, cancellable metadata edits shared by Fabric and Paper. */
public final class ZoneJobs {
    public static final int ONLY_EMPTY = 64;
    /** -1 matches any source; 0..4 match one existing type. */
    public static byte encode(byte selected, int source) {
        if (selected < 0 || selected > 4 || source < -1 || source > 4)
            throw new IllegalArgumentException("无效区域类型");
        return (byte)(selected | (source < 0 ? 0 : source == 0 ? ONLY_EMPTY : (source + 1) << 3));
    }
    public static byte type(byte encoded) {
        int raw = Byte.toUnsignedInt(encoded);
        int filter = (raw >> 3) & 7;
        if ((raw & 128) != 0 || (raw & 7) > 4 || filter > 5 || filter == 1
                || ((raw & ONLY_EMPTY) != 0 && filter != 0)) throw new IllegalArgumentException("无效区域类型");
        return (byte)(raw & 7);
    }
    public static int sourceFilter(byte encoded) {
        type(encoded);
        return filter(Byte.toUnsignedInt(encoded));
    }
    private static int filter(int raw) {
        return (raw & ONLY_EMPTY) != 0 ? 0 : ((raw >> 3) & 7) - 1;
    }
    public static byte next(byte old, byte encoded, boolean include) {
        byte selected = type(encoded);
        if (!include) return old == selected ? 0 : old;
        int source = filter(Byte.toUnsignedInt(encoded));
        return source >= 0 && old != source ? old : selected;
    }
    public static String noChanges(byte encoded, boolean include) {
        if (!include) return "没有所选类型标注可移除";
        int source = sourceFilter(encoded);
        return source == 0 ? "没有未标注格子需要添加" : source > 0
                ? "没有符合原类型且需要修改的格子" : "都已是所选类型";
    }
    public record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public Bounds {
            if (minX > maxX || minY > maxY || minZ > maxZ || minX < -30_000_000 || maxX > 30_000_000
                    || minZ < -30_000_000 || maxZ > 30_000_000 || minY < -2048 || maxY > 2047)
                throw new IllegalArgumentException("范围无效，请检查最小和最大坐标");
        }
        public boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }
    }
    public interface World {
        boolean loaded(int x, int z);
        boolean air(int x, int y, int z);
    }
    public interface Host {
        boolean valid(UUID owner, String dimension);
        void progress(UUID owner, int request, String message, boolean cancellable);
        void receipt(UUID owner, int request, boolean ok, int changed, String message);
        void sync(String dimension, Set<Long> sections);
    }
    private record Delta(byte[] before, byte[] after, BitSet changed) {}
    public static final class Patch {
        public final String dimension;
        private final Map<Long, Delta> sections = new LinkedHashMap<>();
        private int count;
        Patch(String dimension) { this.dimension = dimension; }
        public int count() { return count; }
    }
    private final ZoneData data;
    private final Host host;
    private Job active;
    public ZoneJobs(ZoneData data, Host host) { this.data = data; this.host = host; }
    public boolean busy() { return active != null; }
    public boolean owns(UUID owner) { return active != null && active.owner.equals(owner); }

    public void selection(UUID owner, int request, int part, boolean last, String dim, Bounds bounds,
                          byte encoded, boolean include, long[] packet, java.util.function.Consumer<Patch> committed) {
        if (part == 0) {
            if (busy()) throw new IllegalArgumentException("有区域任务正在处理，请等待完成");
            type(encoded);
            active = new Job(owner, request, dim, null, bounds, encoded, include, committed);
            active.selection = true; active.scanning = false; active.receiving = true;
        }
        Job job = active;
        if (job == null || !job.owner.equals(owner) || job.request != request)
            throw new IllegalArgumentException("选区上传未开始或已取消");
        try {
            if (!job.receiving || !job.selection || job.nextPart != part || !job.dim.equals(dim)
                    || job.encoded != encoded || job.include != include || packet.length % 65 != 0 || packet.length > 2600)
                throw new IllegalArgumentException("选区分包失序或参数变化");
            for (int offset = 0; offset < packet.length; offset += 65) {
                long key = packet[offset];
                int x = ZoneData.keyX(key) << 4, y = ZoneData.keyY(key) << 4, z = ZoneData.keyZ(key) << 4;
                if (x < -30_000_000 || x + 15 > 30_000_000 || z < -30_000_000 || z + 15 > 30_000_000
                        || y < -2048 || y > 2032 || job.air.containsKey(key)) throw new IllegalArgumentException("重复或无效的选区分区");
                var bits = BitSet.valueOf(Arrays.copyOfRange(packet, offset + 1, offset + 65));
                for (int cell = bits.nextSetBit(0); cell >= 0; cell = bits.nextSetBit(cell + 1))
                    if (!bounds.contains(x + (cell & 15), y + (cell >> 8), z + ((cell >> 4) & 15))) bits.clear(cell);
                if (!bits.isEmpty()) { job.air.put(key, bits); job.found += bits.cardinality(); }
            }
            job.nextPart++; job.uploadAge = 0;
            if (last) {
                job.receiving = false; job.prepare = job.air.entrySet().iterator();
                host.progress(owner, request, "选区接收完成 " + job.found + " 格，正在准备标注", true);
            }
        } catch (IllegalArgumentException error) { finish(false, error.getMessage() + "，未修改区域"); throw error; }
    }

    public void fill(UUID owner, int request, String dim, World world, Bounds bounds,
                     int x, int y, int z, byte encoded, boolean include,
                     java.util.function.Consumer<Patch> committed) {
        if (busy()) throw new IllegalArgumentException("有区域任务正在处理，请等待完成或由发起人取消");
        type(encoded);
        if (!bounds.contains(x, y, z)) throw new IllegalArgumentException("起点不在当前作用范围/高度内");
        if (!world.loaded(x, z)) throw new IllegalArgumentException("起点所在区块尚未加载");
        if (!world.air(x, y, z)) throw new IllegalArgumentException("起点不是空气，请重新选点");
        active = new Job(owner, request, dim, world, bounds, encoded, include, committed);
        active.visit(x, y, z);
        host.progress(owner, request, "正在扫描连通空气，尚未写入标注", true);
    }

    public void restore(UUID owner, int request, Patch patch, boolean redo, Runnable committed, Runnable cancelled) {
        if (busy()) throw new IllegalArgumentException("有区域任务正在处理，请等待完成");
        active = new Job(owner, request, patch, redo, committed, cancelled);
        host.progress(owner, request, "正在准备区域" + (redo ? "重做" : "撤销"), true);
    }

    public boolean cancel(UUID owner) {
        if (!owns(owner)) return false;
        if (active.committed) return false;
        finish(false, "已取消，区域数据未修改");
        return true;
    }

    public void tick() {
        if (active == null) return;
        Job job = active;
        try {
            if (!job.committed && !host.valid(job.owner, job.dim)) {
                finish(false, "区域任务已取消：玩家离线、切换维度或失去编辑权限；数据未修改");
                return;
            }
            if (!job.committed) {
                if (job.receiving) {
                    if (++job.uploadAge > 600) { finish(false, "选区上传超时，未修改区域"); return; }
                } else job.step(job.selection || job.restoring ? 65536 : 4096, System.nanoTime() + 3_000_000L);
                if (job.ready) {
                    for (var entry : job.staged.entrySet()) data.putSection(job.dim, entry.getKey(), entry.getValue());
                    job.committed = true;
                    job.onCommit.accept(job.patch);
                    job.sync = job.staged.keySet().iterator();
                    host.progress(job.owner, job.request, "标注已写入，正在同步 " + job.patch.count() + " 格", false);
                }
            } else {
                Set<Long> keys = new LinkedHashSet<>();
                while (keys.size() < 7 && job.sync.hasNext()) keys.add(job.sync.next());
                if (!keys.isEmpty()) host.sync(job.dim, keys);
                if (!job.sync.hasNext()) {
                    String message;
                    if (job.restoring) message = (job.redo ? "已重做 " : "已撤销 ") + job.patch.count() + " 格";
                    else if (job.patch.count() == 0) message = "找到 " + job.found + (job.selection ? " 格选区；" : " 格连通空气；")
                            + noChanges(job.encoded, job.include) + "，0 格需要更新";
                    else message = "已更新 " + job.patch.count() + " 格 · " + (job.selection ? "选区 " : "连通空气 ") + job.found + " 格";
                    if (job.unloaded) message += "；已到未加载区块边界，加载后可继续";
                    finish(true, message);
                    return;
                }
            }
            if (++job.ticks % 10 == 0) host.progress(job.owner, job.request,
                    job.committed ? "正在同步区域 " + job.patch.count() + " 格"
                            : job.receiving ? "正在接收选区 " + job.found + " 格，尚未写入"
                            : job.scanning ? "正在扫描 " + job.found + " 格空气，尚未写入"
                            : "正在准备 " + job.patch.count() + " 格修改，尚未写入", !job.committed);
        } catch (RuntimeException error) {
            finish(false, "区域任务失败：" + error.getMessage());
        }
    }

    private void finish(boolean ok, String message) {
        Job job = active;
        active = null;
        if (!job.committed) job.onCancel.run();
        host.receipt(job.owner, job.request, ok, job.committed ? job.patch.count() : 0, message);
    }

    private final class Job {
        final UUID owner;
        final int request;
        final String dim;
        final World world;
        final Bounds bounds;
        final byte encoded;
        final boolean include, restoring, redo;
        final Patch patch;
        final java.util.function.Consumer<Patch> onCommit;
        Runnable onCancel = () -> {};
        final Map<Long, BitSet> seen = new HashMap<>(), air = new LinkedHashMap<>();
        final ArrayDeque<Long> queue = new ArrayDeque<>();
        final Map<Long, byte[]> staged = new LinkedHashMap<>();
        Iterator<Map.Entry<Long, BitSet>> prepare;
        Iterator<Long> sync;
        Map.Entry<Long, BitSet> section;
        byte[] old, replacement;
        BitSet modified;
        int cell, ticks;
        int nextPart, uploadAge;
        long found;
        boolean scanning = true, ready, committed, unloaded;
        boolean selection, receiving;

        Job(UUID owner, int request, String dim, World world, Bounds bounds, byte encoded, boolean include,
            java.util.function.Consumer<Patch> onCommit) {
            this.owner = owner; this.request = request; this.dim = dim; this.world = world; this.bounds = bounds;
            this.encoded = encoded; this.include = include; this.onCommit = onCommit;
            this.patch = new Patch(dim); restoring = false; redo = false;
        }
        Job(UUID owner, int request, Patch original, boolean redo, Runnable onCommit, Runnable onCancel) {
            this.owner = owner; this.request = request; this.dim = original.dimension;
            this.world = null; this.bounds = null; this.encoded = 0; this.include = true;
            this.patch = original; this.restoring = true; this.redo = redo;
            this.onCommit = ignored -> onCommit.run(); this.onCancel = onCancel;
            for (var entry : original.sections.entrySet()) air.put(entry.getKey(), entry.getValue().changed);
            scanning = false; prepare = air.entrySet().iterator();
        }

        void visit(int x, int y, int z) {
            if (!bounds.contains(x, y, z)) return;
            long key = ZoneData.key(x >> 4, y >> 4, z >> 4);
            int index = ZoneData.index(x, y, z);
            BitSet bits = seen.computeIfAbsent(key, ignored -> new BitSet(4096));
            if (bits.get(index)) return;
            bits.set(index);
            if (!world.loaded(x, z)) { unloaded = true; return; }
            if (!world.air(x, y, z)) return;
            air.computeIfAbsent(key, ignored -> new BitSet(4096)).set(index);
            found++;
            queue.add(((long)x & 0x3ffffffL) << 38 | ((long)z & 0x3ffffffL) << 12 | y & 4095L);
        }

        void step(int budget, long deadline) {
            int handled = 0;
            while (handled < budget && (handled % 64 != 0 || System.nanoTime() < deadline)) {
                if (scanning) {
                    if (queue.isEmpty()) {
                        scanning = false; seen.clear(); prepare = air.entrySet().iterator(); continue;
                    }
                    long packed = queue.removeFirst();
                    int x = (int)(packed >> 38), y = (int)(packed << 52 >> 52), z = (int)(packed << 26 >> 38);
                    visit(x + 1, y, z); visit(x - 1, y, z); visit(x, y + 1, z);
                    visit(x, y - 1, z); visit(x, y, z + 1); visit(x, y, z - 1);
                    handled++; continue;
                }
                if (section == null) {
                    if (!prepare.hasNext()) { ready = true; return; }
                    section = prepare.next();
                    byte[] existing = data.section(dim, section.getKey());
                    old = existing == null ? new byte[4096] : existing.clone();
                    replacement = old.clone(); modified = new BitSet(4096);
                    cell = section.getValue().nextSetBit(0);
                }
                long key = section.getKey();
                byte target;
                if (restoring) target = (redo ? patch.sections.get(key).after : patch.sections.get(key).before)[cell];
                else if (selection) target = next(old[cell], encoded, include);
                else {
                    int x = (ZoneData.keyX(key) << 4) + (cell & 15);
                    int y = (ZoneData.keyY(key) << 4) + (cell >> 8);
                    int z = (ZoneData.keyZ(key) << 4) + ((cell >> 4) & 15);
                    if (!world.loaded(x, z)) throw new IllegalStateException("扫描过的区块已卸载，请保持该区域加载后重试");
                    target = world.air(x, y, z) ? next(old[cell], encoded, include) : old[cell];
                }
                if (target != old[cell]) { replacement[cell] = target; modified.set(cell); }
                handled++;
                cell = section.getValue().nextSetBit(cell + 1);
                if (cell < 0) {
                    if (!modified.isEmpty()) {
                        staged.put(key, replacement);
                        if (!restoring) {
                            patch.sections.put(key, new Delta(old, replacement.clone(), modified));
                            patch.count = Math.addExact(patch.count, modified.cardinality());
                        }
                    }
                    section = null;
                }
            }
        }
    }
}
