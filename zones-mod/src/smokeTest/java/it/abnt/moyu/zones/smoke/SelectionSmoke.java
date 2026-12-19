package it.abnt.moyu.zones.smoke;

import com.moulberry.axiom.clipboard.Selection;
import it.abnt.moyu.zones.ZoneType;
import it.abnt.moyu.zones.client.ClientState;
import it.abnt.moyu.zones.client.axiom.ZoneTool;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import java.nio.file.Files;
import org.slf4j.LoggerFactory;

final class SelectionSmoke {
    private int step, ticks, doneTicks;
    private boolean done;
    private long started;
    private boolean cancelPreparing;
    void start() { ClientTickEvents.END_CLIENT_TICK.register(this::tick); }
    private void tick(Minecraft mc) {
        if(done){if(++doneTicks>60)mc.stop();return;}
        if(mc.level==null||mc.player==null||!ClientState.synced)return;
        try {
            if(!mc.gameDirectory.getName().equals("run-axiom-check"))throw new IllegalStateException("QA directory required");
            if(++ticks>12000)throw new IllegalStateException("Timeout step="+step+": "+ClientState.status);
            if(step==8&&ClientState.jobRunning&&ClientState.jobCancellable){ClientState.cancelJob();step=9;}
            if(step==10&&ClientState.status.startsWith("选区接收完成")){cancelPreparing=true;ClientState.cancelJob();step=11;}
            if(ticks%10!=0||ClientState.pendingCount()>0)return;
            if(step==0){
                Files.deleteIfExists(mc.gameDirectory.toPath().resolve("selection-result.json"));
                mc.options.renderDistance().set(4);mc.options.framerateLimit().set(30);mc.options.pauseOnLostFocus=false;
                if(mc.getSingleplayerServer()!=null)mc.getSingleplayerServer().execute(()->mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID()).setGameMode(GameType.CREATIVE));
                step++;
            } else if(step==1){
                if(!ClientState.creativeSession())return;
                ClientState.sliceMode=false;ClientState.onlyEmpty=false;ClientState.include=true;ClientState.setType(ZoneType.ENV);
                ClientState.box(512,64,512,711,188,711);step=2;
            } else if(step==2){
                check(!ClientState.statusError,"5,000,000-cell box accepted and cleared");
                ClientState.positions(java.util.List.of(new BlockPos(520,65,520).asLong(),new BlockPos(512,64,512).asLong()),ZoneType.ORES_DEEP,true,false);
                step=3;
            } else if(step==3){
                select();
                it.abnt.moyu.zones.client.axiom.AxiomZones.open();
                step=30;
            } else if(step==30){
                if(!ClientState.creativeSession())return;
                check(Selection.selectedBlockCount()==4_999_176,"exact screenshot size: 4,999,176 selected cells");
                ClientState.sliceMode=false;ClientState.onlyEmpty=true;ClientState.include=true;ClientState.setType(ZoneType.ORES_SHALLOW);
                applySelection();
                check(!ClientState.statusError,"Axiom selection accepted: "+ClientState.status);
                started=System.nanoTime();
                Selection.clearSelectionNoHistory();
                step=4;
            } else if(step==4){
                check(!ClientState.statusError,"large selection committed: "+ClientState.status);
                check(ClientState.status.contains("4999175"),"all selected unmarked cells changed, without truncation");
                check(ClientState.DATA.get(ClientState.dim(),711,188,711)==ZoneType.ORES_SHALLOW,"last selected cell synchronized");
                check(ClientState.DATA.get(ClientState.dim(),512,64,512)==ZoneType.ORES_DEEP,"unselected hole preserved");
                check(ClientState.DATA.get(ClientState.dim(),520,65,520)==ZoneType.ORES_DEEP,"only-empty preserves existing selected type");
                check(ClientState.DATA.get(ClientState.dim(),513,64,512)==ZoneType.ENV,"unmarked hole not converted into bounding box");
                LoggerFactory.getLogger("moyu_selection_smoke").info("LARGE_SELECTION_MS={}",(System.nanoTime()-started)/1_000_000);
                ClientState.undo(false);step++;
            } else if(step==5){
                check(!ClientState.statusError&&ClientState.DATA.get(ClientState.dim(),711,188,711)==ZoneType.ENV,"one undo removes the last selected cell");
                check(ClientState.DATA.get(ClientState.dim(),520,65,520)==ZoneType.ORES_DEEP,"undo preserves existing annotation");
                ClientState.undo(true);step++;
            } else if(step==6){
                check(!ClientState.statusError&&ClientState.DATA.get(ClientState.dim(),711,188,711)==ZoneType.ORES_SHALLOW,"one redo restores whole selection");
                select();ClientState.sliceMode=true;ClientState.sliceY=188;ClientState.onlyEmpty=false;ClientState.setType(ZoneType.BREAKABLE);
                applySelection();step++;
            } else if(step==7){
                check(!ClientState.statusError&&ClientState.status.contains("40000"),"single Y changes exactly 40,000 of 4,999,176 selected cells");
                check(ClientState.DATA.get(ClientState.dim(),711,187,711)==ZoneType.ORES_SHALLOW,"layer below remains unchanged");
                check(ClientState.DATA.get(ClientState.dim(),711,188,711)==ZoneType.BREAKABLE,"selected Y updated");
                ClientState.sliceMode=false;ClientState.setType(ZoneType.ORES_DEEP);applySelection();step=8;
            } else if(step==9){
                check(ClientState.status.contains("取消"),"upload cancelled through real protocol");
                check(ClientState.DATA.get(ClientState.dim(),711,188,711)==ZoneType.BREAKABLE,"cancelled upload never changes annotations");
                applySelection();step=10;
            } else if(step==11){
                check(cancelPreparing&&ClientState.status.contains("取消"),"prepared selection cancelled before commit");
                check(ClientState.DATA.get(ClientState.dim(),711,188,711)==ZoneType.BREAKABLE,"cancelled preparation leaves annotations untouched");
                Files.writeString(mc.gameDirectory.toPath().resolve("selection-result.json"),"{\"passed\":true,\"version\":\"0.3.1\",\"selected\":4999176,\"changed\":4999175,\"remote\":"+Boolean.getBoolean("moyu.zones.smoke.remote")+"}");
                LoggerFactory.getLogger("moyu_selection_smoke").info("SELECTION_SMOKE_PASS");done=true;
            }
        }catch(Exception|LinkageError e){
            LoggerFactory.getLogger("moyu_selection_smoke").error("SELECTION_SMOKE_FAIL step="+step,e);done=true;
            try{Files.writeString(mc.gameDirectory.toPath().resolve("selection-failure.txt"),e.toString());}catch(Exception ignored){}
        }
    }
    private static void select(){
        Selection.clearSelectionNoHistory();
        Selection.addAABB(new BlockPos(512,64,512),new BlockPos(711,188,711));
        Selection.subtractAABB(new BlockPos(512,64,512),new BlockPos(519,64,614));
    }
    private static void applySelection() throws Exception {
        var instances=ZoneTool.class.getDeclaredField("instances");instances.setAccessible(true);
        var method=ZoneTool.class.getDeclaredMethod("applyAxiomSelection");method.setAccessible(true);
        method.invoke(((java.util.List<?>)instances.get(null)).getFirst());
    }
    private static void check(boolean ok,String message){
        if(!ok)throw new IllegalStateException(message);
        LoggerFactory.getLogger("moyu_selection_smoke").info("SELECTION_CHECK_OK: {}",message);
    }
}
