package it.abnt.moyu.zones.smoke;

import com.moulberry.axiom.clipboard.Selection;
import it.abnt.moyu.zones.*;
import it.abnt.moyu.zones.client.ClientState;
import it.abnt.moyu.zones.client.axiom.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import java.nio.file.Files;
import java.util.*;
import org.slf4j.LoggerFactory;

/** Runs only in the isolated development instance and optional localhost QA server. */
final class ReplacementSmoke {
    private int step,ticks,doneTicks,checks;
    private boolean done;
    void start(){ClientTickEvents.END_CLIENT_TICK.register(this::tick);}
    private void tick(Minecraft mc){
        if(done){if(++doneTicks>40)mc.stop();return;}
        if(mc.level==null||mc.player==null||!ClientState.synced)return;
        try {
            if(!mc.gameDirectory.getName().equals("run-axiom-check"))throw new IllegalStateException("QA directory required");
            if(mc.getSingleplayerServer()==null&&(mc.getCurrentServer()==null||!"127.0.0.1:25567".equals(mc.getCurrentServer().ip)))
                throw new IllegalStateException("Only the isolated QA server is allowed");
            if(++ticks>2400)throw new IllegalStateException("Timeout step="+step+": "+ClientState.status);
            if(ticks%10!=0||ClientState.pendingCount()>0)return;
            if(step==0){
                Files.deleteIfExists(mc.gameDirectory.toPath().resolve("replacement-result.json"));
                Files.deleteIfExists(mc.gameDirectory.toPath().resolve("replacement-failure.txt"));
                mc.options.renderDistance().set(4);mc.options.framerateLimit().set(30);mc.options.pauseOnLostFocus=false;
                if(mc.getSingleplayerServer()!=null)mc.getSingleplayerServer().execute(()->{
                    var server=mc.getSingleplayerServer();
                    server.getPlayerList().getPlayer(mc.player.getUUID()).setGameMode(GameType.CREATIVE);
                    for(String command:new String[]{"forceload add 48 80 63 95","fill 48 80 93 52 80 93 air"})
                        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),command);
                });
                step++;
            }else if(step==1){
                if(!ClientState.creativeSession())return;
                ClientState.sliceMode=false;ClientState.setSourceFilter(-1);ClientState.setType(ZoneType.ENV);
                ClientState.box(48,32,93,53,80,93);step++;
            }else if(step>=2&&step<=5){
                check(!ClientState.statusError,"seed operation accepted");
                ZoneType[] types={ZoneType.ORES_DEEP,ZoneType.ORES_SHALLOW,ZoneType.BREAKABLE_AND_RESET,ZoneType.BREAKABLE};
                int x=47+step;
                List<Long> positions=new ArrayList<>();
                for(int y=32;y<=44;y++)positions.add(new BlockPos(x,y,93).asLong());
                positions.add(new BlockPos(x,80,93).asLong());
                if(step==2)positions.add(new BlockPos(53,40,93).asLong());
                ClientState.positions(positions,types[step-2],true,-1);step++;
            }else if(step==6){
                AxiomZones.open();step=60;
            }else if(step==60){
                if(!ClientState.creativeSession())return;
                select(48,34,53,43);Selection.subtractAABB(new BlockPos(53,40,93),new BlockPos(53,40,93));
                ClientState.setType(ZoneType.ORES_SHALLOW);ClientState.setSourceFilter(3);applySelection();step=7;
            }else if(step==7){
                net.minecraft.client.Screenshot.grab(mc.gameDirectory,"zone-type-replacement.png",mc.getMainRenderTarget(),1,ignored->{});
                check(!ClientState.statusError&&ClientState.status.contains("10"),"ten deep cells replaced through Axiom selection: "+ClientState.status);
                rows(true);check(at(53,40)==ZoneType.ORES_DEEP,"unselected hole preserved");
                ClientState.undo(false);step++;
            }else if(step==8){rows(false);ClientState.undo(true);step++;
            }else if(step==9){
                rows(true);select(48,32,52,44);ClientState.sliceMode=true;ClientState.sliceY=43;
                ClientState.setSourceFilter(4);ClientState.setType(ZoneType.ORES_DEEP);applySelection();step++;
            }else if(step==10){
                check(!ClientState.statusError&&ClientState.status.contains("2"),"single Y filtered selection changes two cells");
                check(at(49,43)==ZoneType.ORES_DEEP&&at(50,43)==ZoneType.ORES_DEEP,"Y43 included");
                check(at(49,42)==ZoneType.ORES_SHALLOW&&at(49,44)==ZoneType.ORES_DEEP,"adjacent layers unchanged");
                ClientState.sliceMode=false;ClientState.setSourceFilter(3);ClientState.setType(ZoneType.ORES_SHALLOW);
                ClientState.box(48,32,93,52,33,93);step++;
            }else if(step==11){
                check(!ClientState.statusError&&at(49,32)==ZoneType.ORES_SHALLOW&&at(49,33)==ZoneType.ORES_SHALLOW,"box applies source filter");
                check(at(51,32)==ZoneType.BREAKABLE_AND_RESET&&at(52,33)==ZoneType.BREAKABLE&&at(48,33)==ZoneType.ENV,"box preserves other types");
                ClientState.setSourceFilter(4);ClientState.setType(ZoneType.BREAKABLE);
                List<Long> stroke=new ArrayList<>();for(int x=48;x<=52;x++)stroke.add(new BlockPos(x,42,93).asLong());
                ClientState.positions(stroke);step++;
            }else if(step==12){
                check(!ClientState.statusError&&at(49,42)==ZoneType.BREAKABLE&&at(50,42)==ZoneType.BREAKABLE,"brush positions apply source filter");
                check(at(48,42)==ZoneType.ENV&&at(51,42)==ZoneType.BREAKABLE_AND_RESET,"brush preserves nonmatching annotations");
                ClientState.setSourceFilter(3);ClientState.setType(ZoneType.ORES_SHALLOW);
                ClientState.fillAir(new BlockPos(48,80,93),new ZoneJobs.Bounds(48,80,93,52,80,93));step++;
            }else if(step==13){
                check(!ClientState.statusError&&at(49,80)==ZoneType.ORES_SHALLOW,"air changes matching source");
                check(at(48,80)==ZoneType.ENV&&at(50,80)==ZoneType.ORES_SHALLOW&&at(51,80)==ZoneType.BREAKABLE_AND_RESET&&at(52,80)==ZoneType.BREAKABLE,"air traverses other types without replacing them");
                ClientState.fillAir(new BlockPos(48,80,93),new ZoneJobs.Bounds(48,80,93,52,80,93));step++;
            }else if(step==14){
                check(!ClientState.statusError&&ClientState.status.contains("原类型"),"zero matches has accurate feedback");
                ClientState.undo(false);step++;
            }else if(step==15){
                check(at(49,80)==ZoneType.ORES_DEEP,"no-op does not consume an undo step");
                ClientPlayNetworking.send(new Net.V4Request(new Net.Request(100000,0,true,
                        new Net.Edit(Net.KIND_POSITIONS,(byte)2,true,new int[0],new long[]{new BlockPos(48,32,93).asLong()}))));step++;
            }else if(step==16){
                if(at(48,32)!=ZoneType.BREAKABLE)return;
                check(true,"old v4 request remains supported");
                Files.writeString(mc.gameDirectory.toPath().resolve("replacement-result.json"),"{\"passed\":true,\"version\":\"0.3.2\",\"checks\":"+checks+",\"remote\":"+(mc.getSingleplayerServer()==null)+"}");
                LoggerFactory.getLogger("moyu_replacement_smoke").info("REPLACEMENT_SMOKE_PASS checks={}",checks);done=true;
            }
        }catch(Exception|LinkageError error){
            LoggerFactory.getLogger("moyu_replacement_smoke").error("REPLACEMENT_SMOKE_FAIL step="+step+" status="+ClientState.status,error);done=true;
            try{Files.writeString(mc.gameDirectory.toPath().resolve("replacement-failure.txt"),error.toString());}catch(Exception ignored){}
        }
    }
    private ZoneType at(int x,int y){return ClientState.DATA.get(ClientState.dim(),x,y,93);}
    private void rows(boolean replaced){
        ZoneType[] row={ZoneType.ENV,ZoneType.ORES_DEEP,ZoneType.ORES_SHALLOW,ZoneType.BREAKABLE_AND_RESET,ZoneType.BREAKABLE};
        for(int y=32;y<=44;y++)for(int x=0;x<row.length;x++) {
            ZoneType expected=replaced&&x==1&&y>=34&&y<=43?ZoneType.ORES_SHALLOW:row[x];
            check(at(48+x,y)==expected,"row x="+(48+x)+" y="+y+" expected="+expected);
        }
    }
    private static void select(int x0,int y0,int x1,int y1){
        Selection.clearSelectionNoHistory();Selection.addAABB(new BlockPos(x0,y0,93),new BlockPos(x1,y1,93));
    }
    private static void applySelection() throws Exception {
        var field=ZoneTool.class.getDeclaredField("instances");field.setAccessible(true);
        var method=ZoneTool.class.getDeclaredMethod("applyAxiomSelection");method.setAccessible(true);
        method.invoke(((List<?>)field.get(null)).getFirst());
    }
    private void check(boolean ok,String message){
        if(!ok)throw new IllegalStateException(message);
        checks++;LoggerFactory.getLogger("moyu_replacement_smoke").info("REPLACEMENT_CHECK_OK: {}",message);
    }
}
