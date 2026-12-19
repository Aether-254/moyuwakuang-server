package it.abnt.moyu.zonespaper;

import it.abnt.moyu.zones.ZoneData;
import it.abnt.moyu.zones.ZoneType;
import it.abnt.moyu.zones.ZoneJobs;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.*;
import java.nio.file.Path;
import java.util.*;

/** Metadata-only editor bridge; it never regenerates terrain or starts the mining activity. */
public final class ZoneBridge extends JavaPlugin implements Listener {
    private static final String REQUEST="moyu_zones:request_v5", V4="moyu_zones:request_v4", V3="moyu_zones:request_v3", LEGACY="moyu_zones:request_v2", SYNC="moyu_zones:sync", RECEIPT="moyu_zones:receipt_v2";
    private static final int MAX_STROKE=200_000, MAX_BOX=4_000_000;
    private record Change(String dim, long[] positions, byte[] before, byte[] after, ZoneJobs.Patch patch) {
        Change(String dim,long[] positions,byte[] before,byte[] after){this(dim,positions,before,after,null);}
        Change(ZoneJobs.Patch patch){this(patch.dimension,null,null,null,patch);}
    }
    private static final class History {
        final Deque<Change> undo=new ArrayDeque<>(), redo=new ArrayDeque<>();
    }
    private static final class Batch {
        final ZoneWire.Request first;
        final String dimension;
        final List<Long> positions=new ArrayList<>();
        final long created=System.nanoTime();
        int nextPart;
        Batch(ZoneWire.Request request,String dim){first=request;dimension=dim;}
    }
    private final Map<UUID,History> histories=new HashMap<>();
    private final Map<UUID,Batch> batches=new HashMap<>();
    private final Set<UUID> synchronizedPlayers=new HashSet<>();
    private ZoneData data;
    private Path file;
    private boolean dirty;
    private ZoneJobs jobs;

    @Override public void onEnable() {
        file=Bukkit.getWorlds().getFirst().getWorldFolder().toPath().resolve("moyu/zones.dat");
        try {data=ZoneData.load(file);} catch(IOException error){
            getLogger().severe("Cannot read zones; bridge disabled without overwriting: "+error);
            Bukkit.getPluginManager().disablePlugin(this);return;
        }
        var messenger=getServer().getMessenger();
        messenger.registerIncomingPluginChannel(this,REQUEST,(channel,player,message)->receive(player,message));
        messenger.registerIncomingPluginChannel(this,LEGACY,(channel,player,message)->receive(player,message));
        messenger.registerIncomingPluginChannel(this,V3,(channel,player,message)->receive(player,message));
        messenger.registerIncomingPluginChannel(this,V4,(channel,player,message)->receive(player,message));
        messenger.registerOutgoingPluginChannel(this,SYNC);
        messenger.registerOutgoingPluginChannel(this,RECEIPT);
        getServer().getPluginManager().registerEvents(this,this);
        jobs=new ZoneJobs(data,new ZoneJobs.Host(){
            public boolean valid(UUID owner,String dim){var p=Bukkit.getPlayer(owner);return p!=null&&p.isOp()&&(p.getGameMode()==GameMode.CREATIVE||p.getGameMode()==GameMode.SPECTATOR)&&dimension(p.getWorld()).equals(dim);}
            public void progress(UUID owner,int id,String message,boolean cancellable){var p=Bukkit.getPlayer(owner);if(p!=null)ZoneBridge.this.receipt(p,id,true,cancellable?-1:-2,message);}
            public void receipt(UUID owner,int id,boolean ok,int count,String message){var p=Bukkit.getPlayer(owner);if(p!=null)ZoneBridge.this.receipt(p,id,ok,count,message);}
            public void sync(String dim,Set<Long> sections){broadcast(dim,sections);}
        });
        getServer().getScheduler().runTaskTimer(this,jobs::tick,1,1);
        getServer().getScheduler().runTaskTimer(this,()->{
            save(); batches.entrySet().removeIf(e->System.nanoTime()-e.getValue().created>15_000_000_000L);
        },100,100);
        Objects.requireNonNull(getCommand("moyuzones")).setExecutor((sender,command,label,args)->{
            if(args.length>0&&args[0].equalsIgnoreCase("save"))save();
            StringBuilder result=new StringBuilder("MoyuZonesBridge "+getPluginMeta().getVersion()+" | "+file);
            for(ZoneType type:ZoneType.values())if(type!=ZoneType.ENV)result.append(" | ").append(type.key).append('=').append(data.count(type));
            sender.sendMessage(result.toString());return true;
        });
        getLogger().info("Zone editing v5 enabled: "+file+" (no terrain generation)");
    }

    @Override public void onDisable(){save();}
    private void save(){
        if(data==null||!dirty)return;
        try{data.save(file);dirty=false;}catch(IOException error){getLogger().severe("Cannot save zone data: "+error);}
    }

    @EventHandler public void join(PlayerJoinEvent event){
        Bukkit.getScheduler().runTaskLater(this,()->initialSync(event.getPlayer()),20);
    }
    @EventHandler public void channel(PlayerRegisterChannelEvent event){
        if(event.getChannel().equals(SYNC))Bukkit.getScheduler().runTask(this,()->initialSync(event.getPlayer()));
    }
    @EventHandler public void quit(PlayerQuitEvent event){
        UUID id=event.getPlayer().getUniqueId();batches.remove(id);histories.remove(id);synchronizedPlayers.remove(id);
    }
    private void initialSync(Player player){
        if(player.isOnline()&&player.getListeningPluginChannels().contains(SYNC)&&synchronizedPlayers.add(player.getUniqueId()))sendAll(player);
    }

    private void receive(Player player,byte[] message){
        ZoneWire.Request request;
        try{request=ZoneWire.decode(message);}catch(IOException error){getLogger().warning("Rejected malformed zone packet from "+player.getName());return;}
        try{
            if(request.kind()==7){batches.remove(player.getUniqueId());sendAll(player);receipt(player,request.id(),true,0,"区域数据已重新同步");return;}
            // Axiom switches permitted editors to spectator while its editor is open.
            if(!player.isOp()||(player.getGameMode()!=GameMode.CREATIVE&&player.getGameMode()!=GameMode.SPECTATOR))
                throw new IllegalArgumentException("需要 OP 以及创造模式或 Axiom 使用的旁观模式");
            if(request.kind()==9){
                boolean cancelled=jobs.cancel(player.getUniqueId());
                receipt(player,request.id(),cancelled,0,cancelled?"已取消，区域数据未修改":"没有可取消的任务，或任务已进入同步阶段");return;
            }
            if(request.kind()==10){
                if(request.ints().length!=0)throw new IllegalArgumentException("无效选区分包");
                var world=player.getWorld();
                var bounds=new ZoneJobs.Bounds(-30_000_000,world.getMinHeight(),-30_000_000,30_000_000,world.getMaxHeight()-1,30_000_000);
                jobs.selection(player.getUniqueId(),request.id(),request.part(),request.last(),dimension(world),bounds,
                        request.type(),request.include(),request.positions(),patch->{
                            if(patch.count()==0)return;
                            History h=histories.computeIfAbsent(player.getUniqueId(),k->new History());h.undo.addFirst(new Change(patch));h.redo.clear();
                            while(h.undo.size()>64)h.undo.removeLast();dirty=true;
                        });
                if(!request.last())receipt(player,request.id(),true,-3,"选区分批接收中，尚未写入标注");
                return;
            }
            if(jobs.busy())throw new IllegalArgumentException("有区域任务正在处理，请等待完成或由发起人取消");
            String dim=dimension(player.getWorld());
            if(request.kind()==2||request.kind()==3){
                if(request.part()==0)batches.put(player.getUniqueId(),new Batch(request,dim));
                Batch batch=batches.get(player.getUniqueId());
                if(batch==null||batch.first.id()!=request.id()||batch.nextPart!=request.part()||!batch.dimension.equals(dim)
                        ||batch.first.kind()!=request.kind()||batch.first.type()!=request.type()||batch.first.include()!=request.include()
                        ||!Arrays.equals(batch.first.ints(),request.ints())||batch.positions.size()+request.positions().length>MAX_STROKE){
                    batches.remove(player.getUniqueId());throw new IllegalArgumentException("笔画过大或分包失序，未修改区域");
                }
                for(long pos:request.positions())batch.positions.add(pos);
                batch.nextPart++;
                if(!request.last())return;
                batches.remove(player.getUniqueId());
                request=new ZoneWire.Request(request.id(),0,true,request.kind(),request.type(),request.include(),request.ints(),batch.positions.stream().mapToLong(Long::longValue).distinct().toArray());
            }else if(request.part()!=0||!request.last())throw new IllegalArgumentException("无效操作分包");
            if(request.kind()==5||request.kind()==6){undo(player,request);return;}
            if(request.kind()==8){startAir(player,request);return;}
            int expected=switch(request.kind()){case 1,4->6;case 2->0;case 3->2;default->-1;};
            if(expected<0||request.ints().length!=expected)throw new IllegalArgumentException("无效区域操作");
            ZoneJobs.type(request.type());
            List<Long> positions=collect(player.getWorld(),request);
            List<Long> changed=new ArrayList<>();List<Byte> before=new ArrayList<>(),after=new ArrayList<>();Set<Long> sections=new HashSet<>();
            for(long pos:positions){
                int x=ZoneWire.x(pos),y=ZoneWire.y(pos),z=ZoneWire.z(pos);
                if(y<player.getWorld().getMinHeight()||y>=player.getWorld().getMaxHeight())continue;
                byte old=data.get(dim,x,y,z).id;
                byte next=ZoneJobs.next(old,request.type(),request.include());
                if(next==old)continue;
                data.set(dim,x,y,z,next);changed.add(pos);before.add(old);after.add(next);sections.add(ZoneData.key(x>>4,y>>4,z>>4));
            }
            if(!changed.isEmpty()){
                History history=histories.computeIfAbsent(player.getUniqueId(),key->new History());
                history.undo.addFirst(new Change(dim,changed.stream().mapToLong(Long::longValue).toArray(),bytes(before),bytes(after)));
                history.redo.clear();while(history.undo.size()>64)history.undo.removeLast();
                dirty=true;broadcast(dim,sections);
            }
            String type=ZoneType.byId(ZoneJobs.type(request.type())).label;
            String result="已更新 "+changed.size()+" 格 · "+type;
            if(changed.isEmpty())result=ZoneJobs.noChanges(request.type(),request.include())+"，0 格需要更新";
            if(request.kind()==4){
                result=changed.isEmpty()?"找到 "+positions.size()+" 格连通空气；"+ZoneJobs.noChanges(request.type(),request.include())+"，0 格需要更新"
                        :result+" · 连通空气 "+positions.size()+" 格";
            }
            receipt(player,request.id(),true,changed.size(),result);
        }catch(IllegalArgumentException error){receipt(player,request.id(),false,0,error.getMessage());}
    }

    private void startAir(Player player,ZoneWire.Request request){
        if(request.ints().length!=9||request.positions().length!=0)throw new IllegalArgumentException("无效空气范围");
        int[] a=request.ints();World world=player.getWorld();var border=world.getWorldBorder();
        var bounds=new ZoneJobs.Bounds(Math.max(a[3],(int)Math.ceil(Math.max(-30_000_000,border.getCenter().getX()-border.getSize()/2))),
                Math.max(a[4],world.getMinHeight()),Math.max(a[5],(int)Math.ceil(Math.max(-30_000_000,border.getCenter().getZ()-border.getSize()/2))),
                Math.min(a[6],(int)Math.floor(Math.min(30_000_000,border.getCenter().getX()+border.getSize()/2-1))),Math.min(a[7],world.getMaxHeight()-1),
                Math.min(a[8],(int)Math.floor(Math.min(30_000_000,border.getCenter().getZ()+border.getSize()/2-1))));
        if(bounds.contains(a[0],a[1],a[2])&&world.isChunkLoaded(a[0]>>4,a[2]>>4)&&!world.getBlockAt(a[0],a[1],a[2]).getType().isAir())
            throw new IllegalArgumentException("起点是 "+world.getBlockAt(a[0],a[1],a[2]).getType().getKey()+"，需要一个空气格");
        jobs.fill(player.getUniqueId(),request.id(),dimension(world),new ZoneJobs.World(){
            public boolean loaded(int x,int z){return world.isChunkLoaded(x>>4,z>>4);}
            public boolean air(int x,int y,int z){return world.getBlockAt(x,y,z).getType().isAir();}
        },bounds,a[0],a[1],a[2],request.type(),request.include(),patch->{
            if(patch.count()==0)return;
            History history=histories.computeIfAbsent(player.getUniqueId(),key->new History());
            history.undo.addFirst(new Change(patch));history.redo.clear();while(history.undo.size()>64)history.undo.removeLast();dirty=true;
        });
    }

    private void undo(Player player,ZoneWire.Request request){
        History history=histories.computeIfAbsent(player.getUniqueId(),key->new History());
        Deque<Change> from=request.kind()==5?history.undo:history.redo,to=request.kind()==5?history.redo:history.undo;
        Change change=from.pollFirst();
        if(change==null){receipt(player,request.id(),true,0,"没有可撤销或重做的操作");return;}
        if(change.patch!=null){
            jobs.restore(player.getUniqueId(),request.id(),change.patch,request.kind()==6,()->{to.addFirst(change);dirty=true;},()->from.addFirst(change));return;
        }
        byte[] target=request.kind()==5?change.before:change.after;Set<Long> sections=new HashSet<>();
        for(int i=0;i<change.positions.length;i++){
            long pos=change.positions[i];int x=ZoneWire.x(pos),y=ZoneWire.y(pos),z=ZoneWire.z(pos);
            data.set(change.dim,x,y,z,target[i]);sections.add(ZoneData.key(x>>4,y>>4,z>>4));
        }
        to.addFirst(change);dirty=true;broadcast(change.dim,sections);
        receipt(player,request.id(),true,target.length,(request.kind()==5?"已撤销 ":"已重做 ")+target.length+" 格");
    }

    private List<Long> collect(World world,ZoneWire.Request request){
        int[] a=request.ints();List<Long> out=new ArrayList<>();
        switch(request.kind()){
            case 1->{
                int x0=Math.min(a[0],a[3]),x1=Math.max(a[0],a[3]),y0=Math.max(world.getMinHeight(),Math.min(a[1],a[4])),y1=Math.min(world.getMaxHeight()-1,Math.max(a[1],a[4]));
                int z0=Math.min(a[2],a[5]),z1=Math.max(a[2],a[5]);
                long dx=(long)x1-x0+1,dy=(long)y1-y0+1,dz=(long)z1-z0+1;
                if(dx<=0||dy<=0||dz<=0||dx>MAX_BOX||dy>MAX_BOX||dz>MAX_BOX||dx*dy>MAX_BOX||dx*dy*dz>MAX_BOX
                        ||Math.abs((long)x0)>30_000_000||Math.abs((long)x1)>30_000_000||Math.abs((long)z0)>30_000_000||Math.abs((long)z1)>30_000_000)throw new IllegalArgumentException("范围过大，未修改区域");
                for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++)for(int z=z0;z<=z1;z++)out.add(ZoneWire.pack(x,y,z));
            }
            case 2->{for(long pos:request.positions())out.add(pos);}
            case 3->{
                int y0=Math.max(world.getMinHeight(),Math.min(a[0],a[1])),y1=Math.min(world.getMaxHeight()-1,Math.max(a[0],a[1]));
                if((long)request.positions().length*(y1-y0+1)>MAX_BOX)throw new IllegalArgumentException("范围过大");
                for(long xz:request.positions())for(int y=y0;y<=y1;y++)out.add(ZoneWire.pack((int)(xz>>32),y,(int)xz));
            }
            case 4->{
                int limit=Math.max(1,Math.min(MAX_STROKE,a[5])),min=Math.max(world.getMinHeight(),a[3]),max=Math.min(world.getMaxHeight()-1,a[4]);
                String location="("+a[0]+", "+a[1]+", "+a[2]+")";
                if(a[1]<min||a[1]>max)throw new IllegalArgumentException("起点 "+location+" 不在当前作用高度内");
                if(!world.isChunkLoaded(a[0]>>4,a[2]>>4))throw new IllegalArgumentException("起点 "+location+" 所在区块尚未加载");
                var block=world.getBlockAt(a[0],a[1],a[2]).getType();
                if(!block.isAir())throw new IllegalArgumentException("起点 "+location+" 是 "+block.getKey()+"，需要一个空气格");
                Set<Long> visited=new HashSet<>();Deque<Long> queue=new ArrayDeque<>();long start=ZoneWire.pack(a[0],a[1],a[2]);queue.add(start);visited.add(start);
                int[][] offsets={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
                while(!queue.isEmpty()){
                    long pos=queue.removeFirst();out.add(pos);
                    if(out.size()>limit)throw new IllegalArgumentException("空气区域超过上限，整次操作未修改区域");
                    for(int[] d:offsets){
                        int x=ZoneWire.x(pos)+d[0],y=ZoneWire.y(pos)+d[1],z=ZoneWire.z(pos)+d[2];long neighbor=ZoneWire.pack(x,y,z);
                        if(y>=min&&y<=max&&world.isChunkLoaded(x>>4,z>>4)&&visited.add(neighbor)&&world.getBlockAt(x,y,z).getType().isAir())queue.add(neighbor);
                    }
                }
            }
            default->throw new IllegalArgumentException("未知区域操作");
        }
        return out;
    }

    private static String dimension(World world){return switch(world.getEnvironment()){
        case NORMAL->"minecraft:overworld";case NETHER->"minecraft:the_nether";case THE_END->"minecraft:the_end";default->world.getKey().toString();
    };}
    private static byte[] bytes(List<Byte> list){byte[] result=new byte[list.size()];for(int i=0;i<result.length;i++)result[i]=list.get(i);return result;}
    private void receipt(Player player,int id,boolean ok,int count,String message){
        try{player.sendPluginMessage(this,RECEIPT,ZoneWire.receipt(id,ok,count,message));}
        catch(IOException error){throw new IllegalStateException(error);}
    }
    private void sendAll(Player player){
        boolean reset=true;
        for(var entry:data.all().entrySet())if(!entry.getValue().isEmpty()){
            sendSections(player,entry.getKey(),new ArrayList<>(entry.getValue().keySet()),reset);reset=false;
        }
        if(reset)sendSections(player,"minecraft:overworld",List.of(),true);
    }
    private void broadcast(String dim,Set<Long> keys){
        for(Player player:Bukkit.getOnlinePlayers())if(player.getListeningPluginChannels().contains(SYNC))sendSections(player,dim,new ArrayList<>(keys),false);
    }
    private void sendSections(Player player,String dim,List<Long> keys,boolean reset){
        // Bukkit plugin messages are limited to 32 KiB; seven 4096-byte sections fit.
        for(int first=0;first<keys.size()||(first==0&&reset);first+=7){
            try{
                var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                out.writeBoolean(reset&&first==0);ZoneWire.string(out,dim);int end=Math.min(first+7,keys.size());ZoneWire.varInt(out,end-first);
                for(int i=first;i<end;i++){
                    long key=keys.get(i);byte[] section=data.section(dim,key);out.writeLong(key);ZoneWire.varInt(out,section==null?0:section.length);if(section!=null)out.write(section);
                }
                player.sendPluginMessage(this,SYNC,bytes.toByteArray());
            }catch(IOException error){throw new IllegalStateException(error);}
        }
    }
}
