package it.abnt.moyu.zones.client;

import it.abnt.moyu.zones.Net;
import it.abnt.moyu.zones.ZoneData;
import it.abnt.moyu.zones.ZoneType;
import it.abnt.moyu.zones.SelectionMask;
import it.abnt.moyu.zones.ZoneJobs;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameType;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** The local player's editing state and the client-side mirror of the server's zones. */
public final class ClientState {
    /** {@code //type}: env | breakable_and_reset | breakable | ores. */
    public static String baseType = "ores";
    /** {@code //type2}: deep | shallow, only used when baseType is ores. */
    public static boolean deep = false;
    /** {@code //select}: include adds to the current type, exclude removes from it. */
    public static boolean include = true;
    public static boolean onlyEmpty;
    public static int onlyType = -1;
    public static boolean jobRunning, jobCancellable;
    private static int jobRequest = -1;
    public static boolean overlay = true;
    public static boolean sliceMode = false;
    public static int sliceY = 64;
    public static boolean xray = true;
    public static int opacity = 24;
    public static int visibleTypes = 30;
    public static final int MAX_STROKE = 200_000;
    public static String status = "等待服务器同步";
    public static boolean statusError;
    public static boolean synced;
    private static int nextRequest;
    private static final Map<Integer, Long> pending = new LinkedHashMap<>();
    private static Upload upload;
    private static final class Upload {
        final int id;
        final String dimension;
        final SelectionMask cursor;
        final byte type;
        final boolean include;
        int part;
        boolean waiting;
        Upload(int id, SelectionMask cursor, byte type, boolean include) {
            this.id=id;this.cursor=cursor;this.type=type;this.include=include;this.dimension=dim();
        }
    }

    public static final ZoneData DATA = new ZoneData();
    /** Bumped on every sync so renderers know to rebuild. */
    public static int revision;

    private ClientState() {}

    public static ZoneType type() {
        return switch (baseType) {
            case "env" -> ZoneType.ENV;
            case "breakable_and_reset" -> ZoneType.BREAKABLE_AND_RESET;
            case "breakable" -> ZoneType.BREAKABLE;
            default -> deep ? ZoneType.ORES_DEEP : ZoneType.ORES_SHALLOW;
        };
    }

    /** Ore layers generate nether blocks in the nether (basalt/blackstone/quartz… vs. polished basalt/soul soil/debris). */
    public static String label(ZoneType t) {
        boolean nether = dim().equals("minecraft:the_nether");
        return (nether && (t == ZoneType.ORES_DEEP || t == ZoneType.ORES_SHALLOW) ? "下界" : "") + t.label;
    }

    public static void actionBar(String s) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(s), true);
    }

    public static String dim() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? "minecraft:overworld" : mc.level.dimension().identifier().toString();
    }

    // ---- sending edits -------------------------------------------------------------------

    public static boolean creativeSession() {
        Minecraft mc = Minecraft.getInstance();
        // Axiom switches into spectator mode while its permitted editor is active.
        return mc.player != null && mc.gameMode != null && (mc.gameMode.getPlayerMode() == GameType.CREATIVE
                || it.abnt.moyu.zones.client.axiom.AxiomZones.editorCanEdit());
    }

    private static boolean canSend() {
        if (!creativeSession()) {
            feedback("需要创造模式才能标注", true);
            return false;
        }
        if (!ClientPlayNetworking.canSend(Net.Request.TYPE)) {
            feedback("当前工具需要 Moyu Zones / Bridge 0.3.2，请更新主机", true);
            return false;
        }
        return true;
    }

    public static void box(int x0, int y0, int z0, int x1, int y1, int z1) {
        if (!canSend()) return;
        var level=Minecraft.getInstance().level;
        try {
            var bounds=new ZoneJobs.Bounds(Math.min(x0,x1),Math.max(level.getMinY(),Math.min(y0,y1)),Math.min(z0,z1),
                    Math.max(x0,x1),Math.min(level.getMaxY(),Math.max(y0,y1)),Math.max(z0,z1));
            selection(new SelectionMask(bounds,(x,y,z)->true),type(),include,sourceFilter());
        } catch(IllegalArgumentException error){feedback(error.getMessage(),true);}
    }

    public static void selection(SelectionMask cursor, ZoneType type, boolean include, boolean emptyOnly) {
        selection(cursor,type,include,emptyOnly?0:-1);
    }

    public static void selection(SelectionMask cursor, ZoneType type, boolean include, int source) {
        if (!canSend()) return;
        if (!pending.isEmpty() || upload != null) { feedback("上一笔仍在处理，请等待完成或取消",true);return; }
        int id=++nextRequest;
        upload=new Upload(id,cursor,ZoneJobs.encode(type.id,source),include);
        pending.put(id,System.nanoTime());jobRequest=id;jobRunning=true;jobCancellable=true;
        feedback("正在分批提交选区，尚未修改标注",false);
    }

    public static void positions(Collection<Long> pos) {
        positions(pos, type(), include);
    }

    public static void positions(Collection<Long> pos, ZoneType type, boolean include) {
        positions(pos, type, include, sourceFilter());
    }
    public static void positions(Collection<Long> pos, ZoneType type, boolean include, boolean emptyOnly) {
        positions(pos,type,include,emptyOnly?0:-1);
    }
    public static void positions(Collection<Long> pos, ZoneType type, boolean include, int source) {
        if (!canSend()) return;
        if (pos.isEmpty()) { feedback("当前作用层没有选中的格子", false); return; }
        if (pos.size() > MAX_STROKE) { feedback("一次最多标注 200,000 格，请缩小选区", true); return; }
        send(new Net.Edit(Net.KIND_POSITIONS, ZoneJobs.encode(type.id, source), include, new int[0], pos.stream().mapToLong(Long::longValue).toArray()));
    }

    public static int sourceFilter() { return onlyEmpty ? 0 : onlyType; }
    public static void setSourceFilter(int source) {
        ZoneJobs.encode((byte)0,source);
        onlyEmpty=source==0;onlyType=source>0?source:-1;include=true;
    }

    public static void fillAir(BlockPos start, it.abnt.moyu.zones.ZoneJobs.Bounds bounds) {
        if (!canSend()) return;
        send(new Net.Edit(Net.KIND_AIR_BOUNDS, ZoneJobs.encode(type().id, sourceFilter()), include,
                new int[]{start.getX(),start.getY(),start.getZ(),bounds.minX(),bounds.minY(),bounds.minZ(),bounds.maxX(),bounds.maxY(),bounds.maxZ()},new long[0]));
    }

    public static void cancelJob() {
        if (!jobRunning || !jobCancellable) return;
        if(upload!=null){
            int id=upload.id;boolean started=upload.part>0;upload=null;
            if(!started){pending.remove(id);jobRunning=false;jobCancellable=false;jobRequest=-1;feedback("已取消，区域数据未修改",false);return;}
        }
        if(ClientPlayNetworking.canSend(Net.Request.TYPE)) {
            jobCancellable=false;
            send(new Net.Edit(Net.KIND_CANCEL,(byte)0,true,new int[0],new long[0]));
        } else {
            pending.clear();jobRunning=false;jobCancellable=false;jobRequest=-1;
            feedback("连接已中断，停止提交选区；重连后同步检查结果",true);
        }
    }

    public static void fillAir(BlockPos start, int yMin, int yMax, int limit) {
        if (!canSend()) return;
        send(new Net.Edit(Net.KIND_FILL_AIR, ZoneJobs.encode(type().id, sourceFilter()), include,
                new int[]{start.getX(), start.getY(), start.getZ(), yMin, yMax, limit}, new long[0]));
    }

    public static void undo(boolean redo) {
        if (!canSend()) return;
        send(new Net.Edit(redo ? Net.KIND_REDO : Net.KIND_UNDO, (byte) 0, true, new int[0], new long[0]));
    }

    private static void send(Net.Edit edit) {
        int id = ++nextRequest;
        pending.put(id, System.nanoTime());
        feedback("正在提交区域操作 #" + id, false);
        int parts = Math.max(1, (edit.longs().length + 2999) / 3000);
        for (int part = 0; part < parts; part++) {
            long[] positions = java.util.Arrays.copyOfRange(edit.longs(), part * 3000, Math.min(edit.longs().length, (part + 1) * 3000));
            ClientPlayNetworking.send(new Net.Request(id, part, part == parts - 1,
                    new Net.Edit(edit.kind(), edit.zoneType(), edit.include(), edit.ints(), positions)));
        }
    }

    public static void resync() {
        if (!canSend()) return;
        send(new Net.Edit(Net.KIND_RESYNC, (byte)0, true, new int[0], new long[0]));
    }

    public static void onReceipt(Net.Receipt receipt) {
        if (receipt.changed() < 0) {
            if(!pending.containsKey(receipt.id()))return;
            if(receipt.changed()==-3&&upload!=null&&upload.id==receipt.id())upload.waiting=false;
            pending.put(receipt.id(),System.nanoTime());
            jobRequest=receipt.id();jobRunning=true;jobCancellable=receipt.changed()!=-2;
            feedback(receipt.message(),false);return;
        }
        pending.remove(receipt.id());
        if(upload!=null&&upload.id==receipt.id())upload=null;
        if(receipt.id()==jobRequest){jobRunning=false;jobCancellable=false;jobRequest=-1;}
        feedback(receipt.message(), !receipt.accepted());
    }

    public static void feedback(String message, boolean error) {
        status = message;
        statusError = error;
        actionBar((error ? "§c" : "§a") + message);
    }

    public static void tick() {
        if(upload!=null){
            if(!creativeSession()||!dim().equals(upload.dimension)){cancelJob();return;}
            if(!upload.waiting){
                long[] packet=upload.cursor.read(System.nanoTime()+2_000_000L);
                boolean last=upload.cursor.done();
                ClientPlayNetworking.send(new Net.Request(upload.id,upload.part++,last,
                        new Net.Edit(Net.KIND_SELECTION,upload.type,upload.include,new int[0],packet)));
                pending.put(upload.id,System.nanoTime());upload.waiting=true;
                if(last)upload=null;
            }
        }
        if (pending.values().stream().anyMatch(t -> System.nanoTime() - t > 15_000_000_000L)) {
            if(jobRunning&&jobCancellable){cancelJob();return;}
            pending.clear();
            upload=null;jobRunning=false;jobCancellable=false;jobRequest=-1;
            feedback("尚未收到服务端确认；可点重新同步检查结果", true);
        }
    }

    public static int pendingCount() { return pending.size(); }

    public static void reset() {
        DATA.clear(); pending.clear(); synced = false;jobRunning=false;jobCancellable=false;jobRequest=-1;upload=null;
        revision++; status = "等待服务器同步"; statusError = false;
        ZoneRenderer.invalidate(null, new long[0], true);
    }

    public static void setType(ZoneType type) {
        deep = type == ZoneType.ORES_DEEP;
        baseType = type == ZoneType.ORES_DEEP || type == ZoneType.ORES_SHALLOW ? "ores" : type.key;
    }

    public static void onSync(Net.Sync s) {
        if (s.reset()) DATA.clear();
        for (int i = 0; i < s.keys().length; i++) DATA.putSection(s.dim(), s.keys()[i], s.data()[i].length == 0 ? null : s.data()[i]);
        revision++;
        ZoneRenderer.invalidate(s.dim(), s.keys(), s.reset());
        if (!synced) { synced = true; status = "区域数据已同步"; }
    }
}
