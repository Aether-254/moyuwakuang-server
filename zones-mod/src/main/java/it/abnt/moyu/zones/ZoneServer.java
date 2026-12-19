package it.abnt.moyu.zones;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Authoritative zone data for the running world. Lives in {@code <world>/moyu/zones.dat}, so the
 * markings travel with the map folder to the production server.
 */
public final class ZoneServer {
    private static final Logger LOG = LoggerFactory.getLogger("moyu_zones");
    private static final int MAX_FILL = 200_000;
    private static final int MAX_BOX = 4_000_000;
    private static final int UNDO_STEPS = 64;

    /** One undoable step: positions with their old and new type ids. */
    private record Change(String dim, long[] pos, byte[] before, byte[] after, ZoneJobs.Patch patch) {
        Change(String dim,long[] pos,byte[] before,byte[] after){this(dim,pos,before,after,null);}
        Change(ZoneJobs.Patch patch){this(patch.dimension,null,null,null,patch);}
    }

    private static final class History {
        final Deque<Change> undo = new ArrayDeque<>();
        final Deque<Change> redo = new ArrayDeque<>();
    }

    private final MinecraftServer server;
    private final Path file;
    private final ZoneData data;
    private final ZoneJobs jobs;
    private final Map<UUID, History> history = new HashMap<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    private static final class Pending {
        final int id;
        final String dim;
        final Net.Edit first;
        final List<Long> positions = new ArrayList<>();
        final long created = System.nanoTime();
        int nextPart;
        Pending(int id, String dim, Net.Edit first) { this.id = id; this.dim = dim; this.first = first; }
    }
    private record Result(boolean accepted, int changed, String message) {}
    private boolean dirty;
    private int saveCountdown;

    public ZoneServer(MinecraftServer server) {
        this.server = server;
        this.file = server.getWorldPath(LevelResource.ROOT).resolve("moyu").resolve("zones.dat");
        ZoneData loaded;
        try {
            loaded = ZoneData.load(file);
        } catch (IOException e) {
            LOG.error("Could not read {}, starting empty and NOT overwriting it until you fix it", file, e);
            loaded = null;
        }
        this.data = loaded == null ? new ZoneData() : loaded;
        this.readOnly = loaded == null;
        jobs=new ZoneJobs(data,new ZoneJobs.Host(){
            public boolean valid(UUID owner,String dim){var p=server.getPlayerList().getPlayer(owner);return p!=null&&canEdit(p)&&(p.isCreative()||p.isSpectator())&&p.level().dimension().identifier().toString().equals(dim);}
            public void progress(UUID owner,int id,String message,boolean cancellable){var p=server.getPlayerList().getPlayer(owner);if(p!=null)ZoneServer.this.receipt(p,id,new Result(true,cancellable?-1:-2,message));}
            public void receipt(UUID owner,int id,boolean ok,int count,String message){var p=server.getPlayerList().getPlayer(owner);if(p!=null)ZoneServer.this.receipt(p,id,new Result(ok,count,message));}
            public void sync(String dim,Set<Long> sections){broadcast(dim,sections);}
        });
        LOG.info("Zones loaded from {}", file);
    }

    private final boolean readOnly;

    public static boolean canEdit(ServerPlayer p) {
        return p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    // ---- sync ----------------------------------------------------------------------------

    public void sendAll(ServerPlayer p) {
        if (!ServerPlayNetworking.canSend(p, Net.Sync.TYPE)) return;
        boolean first = true;
        for (Map.Entry<String, Map<Long, byte[]>> d : data.all().entrySet()) {
            List<Long> keys = new ArrayList<>(d.getValue().keySet());
            for (int i = 0; i < keys.size() || (first && i == 0); i += Net.SECTIONS_PER_SYNC) {
                int end = Math.min(keys.size(), i + Net.SECTIONS_PER_SYNC);
                long[] k = new long[end - i];
                byte[][] v = new byte[end - i][];
                for (int j = i; j < end; j++) {
                    k[j - i] = keys.get(j);
                    v[j - i] = d.getValue().get(keys.get(j));
                }
                ServerPlayNetworking.send(p, new Net.Sync(first, d.getKey(), k, v));
                first = false;
            }
        }
        if (first) ServerPlayNetworking.send(p, new Net.Sync(true, "minecraft:overworld", new long[0], new byte[0][]));
    }

    private void broadcast(String dim, Set<Long> sections) {
        List<Long> keys = new ArrayList<>(sections);
        for (int i = 0; i < keys.size(); i += Net.SECTIONS_PER_SYNC) {
            int end = Math.min(keys.size(), i + Net.SECTIONS_PER_SYNC);
            long[] k = new long[end - i];
            byte[][] v = new byte[end - i][];
            for (int j = i; j < end; j++) {
                k[j - i] = keys.get(j);
                byte[] s = data.section(dim, keys.get(j));
                v[j - i] = s == null ? new byte[0] : s;
            }
            Net.Sync pkt = new Net.Sync(false, dim, k, v);
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (ServerPlayNetworking.canSend(p, Net.Sync.TYPE)) ServerPlayNetworking.send(p, pkt);
            }
        }
    }

    // ---- edits ---------------------------------------------------------------------------

    public void handle(ServerPlayer p, Net.Edit e) {
        Result result = apply(p, e);
        p.displayClientMessage(Component.literal(result.message), true);
    }

    public void handleRequest(ServerPlayer p, Net.Request request) {
        Net.Edit e = request.edit();
        Result result;
        if (e.kind() == Net.KIND_RESYNC) {
            pending.remove(p.getUUID());
            sendAll(p);
            receipt(p, request.id(), new Result(true, 0, "区域数据已重新同步"));
            return;
        }
        if (!canEdit(p) || (!p.isCreative() && !p.isSpectator()) || readOnly) {
            pending.remove(p.getUUID());
            receipt(p, request.id(), new Result(false, 0, readOnly ? "区域文件读取失败，已停止写入" : "需要 OP 以及创造模式或 Axiom 使用的旁观模式"));
            return;
        }
        if(e.kind()==Net.KIND_CANCEL){boolean cancelled=jobs.cancel(p.getUUID());receipt(p,request.id(),new Result(cancelled,0,cancelled?"已取消，区域数据未修改":"没有可取消任务，或任务已进入同步阶段"));return;}
        if(e.kind()==Net.KIND_SELECTION){
            try {
                if(e.ints().length!=0)throw new IllegalArgumentException("无效选区分包");
                var bounds=new ZoneJobs.Bounds(-30_000_000,p.level().getMinY(),-30_000_000,30_000_000,p.level().getMaxY(),30_000_000);
                jobs.selection(p.getUUID(),request.id(),request.part(),request.last(),p.level().dimension().identifier().toString(),
                        bounds,e.zoneType(),e.include(),e.longs(),patch->{
                            if(patch.count()==0)return;
                            History h=history.computeIfAbsent(p.getUUID(),k->new History());h.undo.addFirst(new Change(patch));h.redo.clear();
                            while(h.undo.size()>UNDO_STEPS)h.undo.removeLast();dirty=true;saveCountdown=100;
                        });
                if(!request.last())receipt(p,request.id(),new Result(true,-3,"选区分批接收中，尚未写入标注"));
            }catch(IllegalArgumentException error){receipt(p,request.id(),new Result(false,0,error.getMessage()));}
            return;
        }
        if(jobs.busy()){receipt(p,request.id(),new Result(false,0,"有区域任务正在处理，请等待完成或由发起人取消"));return;}
        if (e.kind() == Net.KIND_POSITIONS || e.kind() == Net.KIND_COLUMNS) {
            String dimension = p.level().dimension().identifier().toString();
            if (request.part() == 0) pending.put(p.getUUID(), new Pending(request.id(), dimension, e));
            Pending batch = pending.get(p.getUUID());
            if (batch == null || batch.id != request.id() || batch.nextPart != request.part()
                    || !batch.dim.equals(dimension) || batch.first.kind() != e.kind()
                    || batch.first.zoneType() != e.zoneType() || batch.first.include() != e.include()
                    || !java.util.Arrays.equals(batch.first.ints(), e.ints())
                    || batch.positions.size() + e.longs().length > MAX_FILL) {
                pending.remove(p.getUUID());
                receipt(p, request.id(), new Result(false, 0, "笔画过大或分包失序，未修改区域"));
                return;
            }
            for (long position : e.longs()) batch.positions.add(position);
            batch.nextPart++;
            if (!request.last()) return;
            pending.remove(p.getUUID());
            e = new Net.Edit(e.kind(), e.zoneType(), e.include(), e.ints(), batch.positions.stream().mapToLong(Long::longValue).distinct().toArray());
        } else if (request.part() != 0 || !request.last()) {
            receipt(p, request.id(), new Result(false, 0, "无效操作分包"));
            return;
        }
        try{
            if(e.kind()==Net.KIND_AIR_BOUNDS){startAir(p,request.id(),e);return;}
            if(e.kind()==Net.KIND_UNDO||e.kind()==Net.KIND_REDO){
                History h=history.computeIfAbsent(p.getUUID(),k->new History());
                Deque<Change> from=e.kind()==Net.KIND_UNDO?h.undo:h.redo,to=e.kind()==Net.KIND_UNDO?h.redo:h.undo;
                Change change=from.peekFirst();
                if(change!=null&&change.patch!=null){
                    from.removeFirst();jobs.restore(p.getUUID(),request.id(),change.patch,e.kind()==Net.KIND_REDO,()->{to.addFirst(change);dirty=true;saveCountdown=100;},()->from.addFirst(change));return;
                }
            }
            result = apply(p, e);
        }catch(IllegalArgumentException error){result=new Result(false,0,error.getMessage());}
        receipt(p, request.id(), result);
    }

    private void startAir(ServerPlayer p,int request,Net.Edit edit){
        if(edit.ints().length!=9||edit.longs().length!=0)throw new IllegalArgumentException("无效空气范围");
        int[] a=edit.ints();ServerLevel level=p.level();var border=level.getWorldBorder();
        var bounds=new ZoneJobs.Bounds(Math.max(a[3],(int)Math.ceil(Math.max(-30_000_000,border.getMinX()))),Math.max(a[4],level.getMinY()),
                Math.max(a[5],(int)Math.ceil(Math.max(-30_000_000,border.getMinZ()))),Math.min(a[6],(int)Math.floor(Math.min(30_000_000,border.getMaxX()-1))),
                Math.min(a[7],level.getMaxY()),Math.min(a[8],(int)Math.floor(Math.min(30_000_000,border.getMaxZ()-1))));
        BlockPos seed=new BlockPos(a[0],a[1],a[2]);
        if(bounds.contains(a[0],a[1],a[2])&&level.isLoaded(seed)&&!level.getBlockState(seed).isAir())
            throw new IllegalArgumentException("起点是 "+BuiltInRegistries.BLOCK.getKey(level.getBlockState(seed).getBlock())+"，需要一个空气格");
        jobs.fill(p.getUUID(),request,level.dimension().identifier().toString(),new ZoneJobs.World(){
            public boolean loaded(int x,int z){return level.hasChunk(x>>4,z>>4);}
            public boolean air(int x,int y,int z){return level.getBlockState(new BlockPos(x,y,z)).isAir();}
        },bounds,a[0],a[1],a[2],edit.zoneType(),edit.include(),patch->{
            if(patch.count()==0)return;
            History h=history.computeIfAbsent(p.getUUID(),k->new History());h.undo.addFirst(new Change(patch));h.redo.clear();
            while(h.undo.size()>UNDO_STEPS)h.undo.removeLast();dirty=true;saveCountdown=100;
        });
    }

    private void receipt(ServerPlayer player, int id, Result result) {
        if (ServerPlayNetworking.canSend(player, Net.Receipt.TYPE)) {
            ServerPlayNetworking.send(player, new Net.Receipt(id, result.accepted, result.changed, result.message));
        }
        player.displayClientMessage(Component.literal(result.message), true);
    }

    private Result apply(ServerPlayer p, Net.Edit e) {
        if(jobs.busy())return new Result(false,0,"有区域任务正在处理，请等待完成");
        if (!canEdit(p)) {
            return new Result(false, 0, "需要 OP（作弊权限）才能标区域");
        }
        if (readOnly) {
            return new Result(false, 0, "区域文件读取失败，已停止写入，查看日志");
        }
        ServerLevel level = p.level();
        String dim = level.dimension().identifier().toString();
        History h = history.computeIfAbsent(p.getUUID(), k -> new History());
        if (e.kind() == Net.KIND_UNDO || e.kind() == Net.KIND_REDO) {
            Deque<Change> from = e.kind() == Net.KIND_UNDO ? h.undo : h.redo;
            Deque<Change> to = e.kind() == Net.KIND_UNDO ? h.redo : h.undo;
            Change c = from.pollFirst();
            if (c == null) {
                return new Result(true, 0, e.kind() == Net.KIND_UNDO ? "没有可撤销的操作" : "没有可重做的操作");
            }
            if(c.patch!=null){from.addFirst(c);return new Result(false,0,"请使用新版区域工具撤销此空气任务");}
            byte[] target = e.kind() == Net.KIND_UNDO ? c.before : c.after;
            Set<Long> touched = new HashSet<>();
            for (int i = 0; i < c.pos.length; i++) {
                int x = BlockPos.getX(c.pos[i]), y = BlockPos.getY(c.pos[i]), z = BlockPos.getZ(c.pos[i]);
                data.set(c.dim, x, y, z, target[i]);
                touched.add(ZoneData.key(x >> 4, y >> 4, z >> 4));
            }
            to.addFirst(c);
            changed(c.dim, touched);
            return new Result(true, c.pos.length, (e.kind() == Net.KIND_UNDO ? "已撤销 " : "已重做 ") + c.pos.length + " 格");
        }

        int expectedInts = switch (e.kind()) { case Net.KIND_BOX, Net.KIND_FILL_AIR -> 6; case Net.KIND_COLUMNS -> 2; case Net.KIND_POSITIONS -> 0; default -> -1; };
        if (expectedInts < 0 || e.ints().length != expectedInts) {
            return new Result(false, 0, "无效区域操作");
        }
        byte selected=ZoneJobs.type(e.zoneType());
        if(e.kind()==Net.KIND_FILL_AIR){
            int[] a=e.ints();BlockPos seed=new BlockPos(a[0],a[1],a[2]);
            String location="("+a[0]+", "+a[1]+", "+a[2]+")";
            if(a[1]<Math.max(level.getMinY(),a[3])||a[1]>Math.min(level.getMaxY(),a[4]))return new Result(false,0,"起点 "+location+" 不在当前作用高度内");
            if(!level.isLoaded(seed))return new Result(false,0,"起点 "+location+" 所在区块尚未加载");
            var state=level.getBlockState(seed);
            if(!state.isAir())return new Result(false,0,"起点 "+location+" 是 "+BuiltInRegistries.BLOCK.getKey(state.getBlock())+"，需要一个空气格");
        }
        List<Long> positions = collect(level, e);
        if (positions == null) {
            return new Result(false, 0, "范围过大或空气填充超过上限，未修改区域");
        }
        ZoneType type = ZoneType.byId(selected);
        List<Long> pos = new ArrayList<>();
        List<Byte> before = new ArrayList<>();
        List<Byte> after = new ArrayList<>();
        Set<Long> touched = new HashSet<>();
        for (long packed : positions) {
            int x = BlockPos.getX(packed), y = BlockPos.getY(packed), z = BlockPos.getZ(packed);
            if (y < level.getMinY() || y > level.getMaxY()) continue;
            byte old = data.get(dim, x, y, z).id;
            byte now;
            now=ZoneJobs.next(old,e.zoneType(),e.include());
            if (now == old) continue;
            data.set(dim, x, y, z, now);
            pos.add(packed);
            before.add(old);
            after.add(now);
            touched.add(ZoneData.key(x >> 4, y >> 4, z >> 4));
        }
        if (pos.isEmpty()) {
            String prefix=e.kind()==Net.KIND_FILL_AIR?"找到 "+positions.size()+" 格连通空气；":"已检查：";
            return new Result(true, 0, prefix+ZoneJobs.noChanges(e.zoneType(),e.include())+"，0 格需要更新");
        }
        Change c = new Change(dim, pos.stream().mapToLong(Long::longValue).toArray(), toBytes(before), toBytes(after));
        h.undo.addFirst(c);
        h.redo.clear();
        while (h.undo.size() > UNDO_STEPS) h.undo.pollLast();
        changed(dim, touched);
        return new Result(true, pos.size(), "已更新 " + pos.size() + " 格 · " + type.label+(e.kind()==Net.KIND_FILL_AIR?" · 连通空气 "+positions.size()+" 格":""));
    }

    /** Expands an edit into concrete block positions, or null if it is over the size limits. */
    private static List<Long> collect(ServerLevel level, Net.Edit e) {
        int[] a = e.ints();
        List<Long> out = new ArrayList<>();
        switch (e.kind()) {
            case Net.KIND_BOX -> {
                int x0 = Math.min(a[0], a[3]), x1 = Math.max(a[0], a[3]);
                int y0 = Math.max(level.getMinY(), Math.min(a[1], a[4])), y1 = Math.min(level.getMaxY(), Math.max(a[1], a[4]));
                int z0 = Math.min(a[2], a[5]), z1 = Math.max(a[2], a[5]);
                long dx = (long)x1 - x0 + 1, dy = (long)y1 - y0 + 1, dz = (long)z1 - z0 + 1;
                if (dx <= 0 || dy <= 0 || dz <= 0 || dx > MAX_BOX || dy > MAX_BOX || dz > MAX_BOX || dx * dy > MAX_BOX || dx * dy * dz > MAX_BOX) return null;
                if (Math.abs((long)x0) > 30_000_000 || Math.abs((long)x1) > 30_000_000 || Math.abs((long)z0) > 30_000_000 || Math.abs((long)z1) > 30_000_000) return null;
                for (int x = x0; x <= x1; x++)
                    for (int y = y0; y <= y1; y++)
                        for (int z = z0; z <= z1; z++) out.add(BlockPos.asLong(x, y, z));
            }
            case Net.KIND_POSITIONS -> {
                for (long l : e.longs()) out.add(l);
            }
            case Net.KIND_COLUMNS -> {
                int y0 = Math.max(level.getMinY(), Math.min(a[0], a[1])), y1 = Math.min(level.getMaxY(), Math.max(a[0], a[1]));
                if ((long) e.longs().length * (y1 - y0 + 1) > MAX_BOX) return null;
                for (long xz : e.longs()) {
                    int x = (int) (xz >> 32), z = (int) xz;
                    for (int y = y0; y <= y1; y++) out.add(BlockPos.asLong(x, y, z));
                }
            }
            case Net.KIND_FILL_AIR -> {
                int limit = Math.min(MAX_FILL, Math.max(1, a[5]));
                int yMin = Math.max(level.getMinY(), a[3]), yMax = Math.min(level.getMaxY(), a[4]);
                BlockPos start = new BlockPos(a[0], a[1], a[2]);
                if (!level.getBlockState(start).isAir()) return out;
                Set<Long> seen = new HashSet<>();
                ArrayDeque<BlockPos> queue = new ArrayDeque<>();
                queue.add(start);
                seen.add(start.asLong());
                while (!queue.isEmpty()) {
                    BlockPos b = queue.poll();
                    out.add(b.asLong());
                    if (out.size() > limit) return null;
                    for (BlockPos n : new BlockPos[]{b.above(), b.below(), b.north(), b.south(), b.east(), b.west()}) {
                        if (n.getY() < yMin || n.getY() > yMax) continue;
                        if (!level.isLoaded(n)) continue;
                        if (seen.add(n.asLong()) && level.getBlockState(n).isAir()) queue.add(n);
                    }
                }
            }
            default -> {
            }
        }
        return out;
    }

    private void changed(String dim, Set<Long> sections) {
        dirty = true;
        saveCountdown = 100;
        broadcast(dim, sections);
    }

    public void tick() {
        jobs.tick();
        pending.entrySet().removeIf(e -> System.nanoTime() - e.getValue().created > 15_000_000_000L);
        if (dirty && --saveCountdown <= 0) save();
    }

    public void save() {
        if (!dirty || readOnly) return;
        try {
            data.save(file);
            dirty = false;
        } catch (IOException e) {
            LOG.error("Could not save zones to {}", file, e);
            saveCountdown = 200;
        }
    }

    public String stats() {
        StringBuilder b = new StringBuilder();
        for (ZoneType t : ZoneType.values()) {
            if (t == ZoneType.ENV) continue;
            b.append(t.label).append(' ').append(data.count(t)).append("  ");
        }
        return b.toString().trim();
    }

    private static byte[] toBytes(List<Byte> l) {
        byte[] b = new byte[l.size()];
        for (int i = 0; i < b.length; i++) b[i] = l.get(i);
        return b;
    }
}
