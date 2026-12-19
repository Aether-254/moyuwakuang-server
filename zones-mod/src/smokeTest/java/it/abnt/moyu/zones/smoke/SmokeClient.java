package it.abnt.moyu.zones.smoke;

import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.tools.ToolManager;
import it.abnt.moyu.zones.ZoneType;
import it.abnt.moyu.zones.ZoneJobs;
import it.abnt.moyu.zones.client.ClientState;
import it.abnt.moyu.zones.client.ZoneRenderer;
import it.abnt.moyu.zones.client.axiom.AxiomZones;
import it.abnt.moyu.zones.client.axiom.ZoneTool;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import org.slf4j.LoggerFactory;
import java.nio.file.Files;
import java.util.ArrayList;

/** Only included in Loom's isolated development run, never the release jar. */
public final class SmokeClient implements ClientModInitializer {
    private int step=-2,ticks,exitTicks,renderWait;
    private boolean done;
    private final boolean remote=Boolean.getBoolean("moyu.zones.smoke.remote");
    private final boolean airTest=Boolean.getBoolean("moyu.zones.smoke.air");
    @Override public void onInitializeClient() {
        if(Boolean.getBoolean("moyu.zones.smoke.shop")){new ShopClientSmoke().start();return;}
        if(Boolean.getBoolean("moyu.zones.smoke.replacement")){new ReplacementSmoke().start();return;}
        if(Boolean.getBoolean("moyu.zones.smoke.selection")){new SelectionSmoke().start();return;}
        if(!Boolean.getBoolean("moyu.zones.smoke"))return;
        var directory=Minecraft.getInstance().gameDirectory.toPath();
        try{if(airTest)Files.deleteIfExists(directory.resolve("air-result.json"));}catch(Exception error){throw new IllegalStateException(error);}
        if(!directory.getFileName().toString().equals("run-axiom-check"))throw new IllegalStateException("Invalid test directory");
        try{Files.deleteIfExists(directory.resolve("smoke-failure.txt"));Files.deleteIfExists(directory.resolve(remote?"bridge-result.json":"smoke-result.json"));}catch(Exception error){throw new IllegalStateException(error);}
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }
    private void tick(Minecraft mc){
        if(done){if(++exitTicks>=100)mc.stop();return;}
        if(mc.level==null||mc.player==null||!ClientState.synced)return;
        if(!mc.gameDirectory.getName().equals("run-axiom-check"))throw new IllegalStateException("Smoke test must use an isolated game directory");
        try{
            mc.getWindow().setTitle("MOYU ZONES - ISOLATED QA");
            if(++ticks>2400)throw new IllegalStateException("Timed out at step "+step+": "+ClientState.status);
            if(step==44&&ClientState.jobRunning&&ClientState.jobCancellable){ClientState.cancelJob();step=45;}
            if(ticks%15!=0||ClientState.pendingCount()>0)return;
            if(step==-2){
                mc.options.renderDistance().set(4);mc.options.simulationDistance().set(5);
                mc.options.framerateLimit().set(30);mc.options.pauseOnLostFocus=false;mc.options.save();
                if(!remote)mc.getSingleplayerServer().execute(()->{
                    var server=mc.getSingleplayerServer();
                    server.getPlayerList().getPlayer(mc.player.getUUID()).setGameMode(GameType.CREATIVE);
                    if(airTest)for(String command:new String[]{"forceload add 0 79 165 163",
                            "fill 79 64 79 82 67 82 minecraft:stone","fill 80 65 80 81 66 81 minecraft:air",
                            "fill 0 80 100 31 95 163 minecraft:air","fill 32 80 100 63 95 163 minecraft:air"})
                        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),command);
                });
                step++;
            }else if(step==-1){
                if(!ClientState.creativeSession())return;
                if(airTest){ClientState.onlyEmpty=false;ClientState.setType(ZoneType.ENV);ClientState.box(0,64,79,165,135,163);}
                step=-3;
            }else if(step==-3){
                ClientState.setType(ZoneType.ENV);ClientState.include=true;
                ClientState.box(-4,64,-4,55,74,55);
                require(ClientState.pendingCount()==1,"isolated baseline reset submitted");step=0;
            }else if(step==0){
                require(ClientState.DATA.count(ZoneType.ORES_DEEP)==0&&ClientState.DATA.count(ZoneType.ORES_SHALLOW)==0,"isolated baseline cleared");
                if(!remote)mc.getSingleplayerServer().execute(()->{
                    var p=mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID());
                    p.setGameMode(GameType.CREATIVE);
                });
                mc.player.setPos(0.5,75,14.5);mc.player.setYRot(180);mc.player.setXRot(38);
                mc.player.getAbilities().flying=true;
                step++;
            }else if(step==1){
                if(!ClientState.creativeSession())return;
                require(AxiomZones.ready(),"Axiom registered");
                ClientState.setType(ZoneType.ORES_SHALLOW);
                ClientState.box(-4,65,-4,4,69,4);step++;
            }else if(step==2){
                require(ClientState.DATA.get(ClientState.dim(),0,67,0)==ZoneType.ORES_SHALLOW,"new zone synchronized");
                require(ClientState.status.contains("405"),"405-cell server receipt: "+ClientState.status);
                ClientState.setType(ZoneType.ORES_DEEP);ClientState.box(-2,66,-2,2,68,2);step++;
            }else if(step==3){
                require(ClientState.DATA.get(ClientState.dim(),0,67,0)==ZoneType.ORES_DEEP,"retype updated client mirror");
                ClientState.undo(false);step++;
            }else if(step==4){
                require(ClientState.DATA.get(ClientState.dim(),0,67,0)==ZoneType.ORES_SHALLOW,"undo updated client mirror");
                ClientState.undo(true);step++;
            }else if(step==5){
                require(ClientState.DATA.get(ClientState.dim(),0,67,0)==ZoneType.ORES_DEEP,"redo updated client mirror");
                AxiomZones.open();step++;
            }else if(step==6){
                if(ZoneRenderer.renderedFaces==0&&++renderWait<10)return;
                require(EditorUI.isActive(),"Axiom editor opened");
                require(ClientState.creativeSession(),"actual creative session preserved with Axiom camera player");
                LoggerFactory.getLogger("moyu_zones_smoke").info("Render diagnostics: frames={}, faces={}, dim={}, tool={}",ZoneRenderer.renderedFrames,ZoneRenderer.renderedFaces,ClientState.dim(),ToolManager.getCurrentTool().name());
                require(ZoneRenderer.renderedFaces>0,"zone mesh drawn in Axiom callback");
                Screenshot.grab(mc.gameDirectory,"zone-volume.png",mc.getMainRenderTarget(),1,message->{});
                ClientState.sliceMode=true;ClientState.sliceY=67;step++;
            }else if(step==7){
                require(ZoneRenderer.renderedFaces>0,"buried single-Y layer drawn");
                ClientState.resync();step++;
            }else if(step==8){
                require(ClientState.DATA.get(ClientState.dim(),0,67,0)==ZoneType.ORES_DEEP,"full resync preserved edits");
                if(!remote)Screenshot.grab(mc.gameDirectory,"zone-single-y.png",mc.getMainRenderTarget(),1,message->{});
                var positions=new ArrayList<Long>();
                for(int i=0;i<4001;i++)positions.add(BlockPos.asLong(32+i%21,64+(i/21)%10,32+i/210));
                ClientState.positions(positions,ZoneType.BREAKABLE,true);step++;
            }else if(step==9){
                require(ClientState.status.contains("4001"),"multi-packet stroke committed once with 4001 cells: "+ClientState.status);
                require(ClientState.DATA.get(ClientState.dim(),32,64,32)==ZoneType.BREAKABLE,"first stroke packet synchronized");
                require(ClientState.DATA.get(ClientState.dim(),32+4000%21,64+(4000/21)%10,32+4000/210)==ZoneType.BREAKABLE,"last stroke packet synchronized");
                ClientState.undo(false);step++;
            }else if(step==10){
                require(ClientState.DATA.get(ClientState.dim(),32,64,32)==ZoneType.ENV,"one undo removed first stroke packet");
                require(ClientState.DATA.get(ClientState.dim(),32+4000%21,64+(4000/21)%10,32+4000/210)==ZoneType.ENV,"one undo removed last stroke packet");
                step=airTest?20:remote?16:11;
            }else if(step>=11&&step<=15){
                String[] names={"Moyu Zone Box","Moyu Zone Brush","Moyu Zone Eraser","Moyu Zone Picker","Moyu Zone Air"};
                String name=names[step-11];boolean found=false;
                var tools=ToolManager.getTools();
                for(int i=0;i<tools.size();i++)if(tools.get(i).name().equals(name)){ToolManager.setCurrentToolIndex(i);found=true;break;}
                require(found,name+" registered and selectable");step++;
            }else if(step==20){
                ClientState.setType(ZoneType.ENV);ClientState.include=true;
                ClientState.box(79,64,79,82,67,82);step++;
            }else if(step==21){
                ClientState.setType(ZoneType.BREAKABLE_AND_RESET);
                ClientState.fillAir(new BlockPos(79,65,80),-64,319,50_000);step++;
            }else if(step==22){
                require(ClientState.statusError&&ClientState.status.contains("minecraft:stone"),"non-air seed rejected with its actual block name");
                ClientState.fillAir(new BlockPos(80,65,80),-64,319,50_000);step++;
            }else if(step==23){
                require(!ClientState.statusError&&ClientState.status.contains("已更新 8 格"),"one air seed fills all 8 connected cavity cells");
                ClientState.fillAir(new BlockPos(80,65,80),-64,319,50_000);step++;
            }else if(step==24){
                require(!ClientState.statusError&&ClientState.status.contains("找到 8 格")&&ClientState.status.contains("都已是"),"unchanged fill distinguishes 8 matching cells from invalid seed");
                ClientState.undo(false);step++;
            }else if(step==25){
                require(ClientState.DATA.get(ClientState.dim(),80,65,80)==ZoneType.ENV,"one undo clears cavity marking");
                ClientState.fillAir(new BlockPos(80,65,80),65,65,50_000);step++;
            }else if(step==26){
                require(!ClientState.statusError&&ClientState.status.contains("已更新 4 格"),"single-Y fills exactly four cells in 2x2x2 cavity");
                require(ClientState.DATA.get(ClientState.dim(),80,66,80)==ZoneType.ENV,"upper cavity layer remains untouched");
                ClientState.fillAir(new BlockPos(80,65,80),66,66,50_000);step++;
            }else if(step==27){
                require(ClientState.statusError&&ClientState.status.contains("作用高度"),"out-of-layer seed rejected explicitly");
                ClientState.fillAir(new BlockPos(80,65,80),-64,319,7);step++;
            }else if(step==28){
                require(ClientState.statusError&&ClientState.status.contains("超过上限"),"oversized cavity rejected atomically");
                require(ClientState.DATA.get(ClientState.dim(),80,66,80)==ZoneType.ENV,"rejected fill leaves upper layer unchanged");
                var tools=ToolManager.getTools();
                for(int i=0;i<tools.size();i++)if(tools.get(i).name().equals("Moyu Zone Air")){ToolManager.setCurrentToolIndex(i);ToolManager.setToolSelected(true);}
                var instances=ZoneTool.class.getDeclaredField("instances");instances.setAccessible(true);
                for(Object value:(java.util.List<?>)instances.get(null)){
                    ZoneTool tool=(ZoneTool)value;
                    if(tool.name().equals("Moyu Zone Air")){
                        var seed=ZoneTool.class.getDeclaredField("airSeed");seed.setAccessible(true);seed.set(tool,new BlockPos(80,65,80));
                    }
                }
                step++;
            }else if(step==29){
                var instances=ZoneTool.class.getDeclaredField("instances");instances.setAccessible(true);
                for(Object value:(java.util.List<?>)instances.get(null)){
                    ZoneTool tool=(ZoneTool)value;if(!tool.name().equals("Moyu Zone Air"))continue;
                    var preview=ZoneTool.class.getDeclaredField("boxPreview");preview.setAccessible(true);Object box=preview.get(tool);
                    var argsField=box.getClass().getDeclaredField("lastArgs");argsField.setAccessible(true);Object args=argsField.get(box);
                    require(args!=null,"Air start outline rendered");
                    for(String axis:new String[]{"X","Y","Z"}){
                        var min=args.getClass().getDeclaredField("min"+axis);min.setAccessible(true);
                        var max=args.getClass().getDeclaredField("max"+axis);max.setAccessible(true);
                        require(Math.abs(max.getFloat(args)-min.getFloat(args)-1f)<.0001f,"Air outline spans exactly one block on "+axis);
                    }
                }
                ClientState.sliceMode=false;step=30;
            }else if(step==30){
                ClientState.onlyEmpty=false;ClientState.setType(ZoneType.ENV);ClientState.box(0,80,100,65,95,163);step++;
            }else if(step==31){
                ClientState.setType(ZoneType.ORES_DEEP);ClientState.box(0,80,100,1,81,101);step++;
            }else if(step==32){
                ClientState.setType(ZoneType.ORES_SHALLOW);ClientState.onlyEmpty=true;
                ClientState.fillAir(new BlockPos(0,80,100),new ZoneJobs.Bounds(0,80,100,63,95,163));step++;
            }else if(step==33){
                require(!ClientState.statusError&&ClientState.status.contains("已更新 65528 格"),"bounded Air passes old 50000 limit and skips eight existing labels: "+ClientState.status);
                require(ClientState.DATA.get(ClientState.dim(),0,80,100)==ZoneType.ORES_DEEP,"Air only-empty preserves original deep zone");
                require(ClientState.DATA.get(ClientState.dim(),63,95,163)==ZoneType.ORES_SHALLOW,"last section of large Air fill synchronized");
                ClientState.undo(false);step++;
            }else if(step==34){
                require(ClientState.DATA.get(ClientState.dim(),63,95,163)==ZoneType.ENV,"large Air undo restores distant end");
                require(ClientState.DATA.get(ClientState.dim(),0,80,100)==ZoneType.ORES_DEEP,"large Air undo keeps preexisting labels");
                ClientState.undo(true);step++;
            }else if(step==35){
                require(ClientState.DATA.get(ClientState.dim(),63,95,163)==ZoneType.ORES_SHALLOW,"large Air redo synchronized");
                ClientState.setType(ZoneType.BREAKABLE);ClientState.box(63,80,100,64,80,100);step++;
            }else if(step==36){
                require(ClientState.DATA.get(ClientState.dim(),63,80,100)==ZoneType.ORES_SHALLOW,"Box only-empty preserves existing type");
                require(ClientState.DATA.get(ClientState.dim(),64,80,100)==ZoneType.BREAKABLE,"Box only-empty adds unmarked cell");
                ClientState.positions(java.util.List.of(BlockPos.asLong(0,80,100),BlockPos.asLong(65,80,100)),ZoneType.BREAKABLE_AND_RESET,true);step++;
            }else if(step==37){
                require(ClientState.DATA.get(ClientState.dim(),0,80,100)==ZoneType.ORES_DEEP,"Brush only-empty preserves existing type");
                require(ClientState.DATA.get(ClientState.dim(),65,80,100)==ZoneType.BREAKABLE_AND_RESET,"Brush only-empty adds unmarked cell");
                ClientState.onlyEmpty=false;ClientState.setType(ZoneType.ENV);ClientState.box(0,80,100,65,95,163);step++;
            }else if(step==38){
                ClientState.setType(ZoneType.BREAKABLE_AND_RESET);
                ClientState.fillAir(new BlockPos(0,80,100),new ZoneJobs.Bounds(0,80,100,63,83,163));step++;
            }else if(step==39){
                require(!ClientState.statusError&&ClientState.status.contains("已更新 16384 格"),"inclusive Y ceiling fills exactly four layers");
                require(ClientState.DATA.get(ClientState.dim(),63,83,163)==ZoneType.BREAKABLE_AND_RESET,"Y ceiling layer included");
                require(ClientState.DATA.get(ClientState.dim(),63,84,163)==ZoneType.ENV,"layer above Y ceiling untouched");
                var instances=ZoneTool.class.getDeclaredField("instances");instances.setAccessible(true);
                for(Object value:(java.util.List<?>)instances.get(null)){
                    ZoneTool tool=(ZoneTool)value;if(!tool.name().equals("Moyu Zone Air"))continue;
                    var mode=ZoneTool.class.getDeclaredField("airRangeMode");mode.setAccessible(true);mode.setInt(tool,1);
                    var ceiling=ZoneTool.class.getDeclaredField("airMaxY");ceiling.setAccessible(true);((int[])ceiling.get(tool))[0]=83;
                    var bounds=ZoneTool.class.getDeclaredMethod("airBounds");bounds.setAccessible(true);
                    var actual=(ZoneJobs.Bounds)bounds.invoke(tool);
                    require(actual.minY()==mc.level.getMinY()&&actual.maxY()==83,"actual Axiom below-Y setting uses world floor and inclusive ceiling");
                    ClientState.sliceMode=true;ClientState.sliceY=82;actual=(ZoneJobs.Bounds)bounds.invoke(tool);
                    require(actual.minY()==82&&actual.maxY()==82,"single-Y intersects Air bounds");ClientState.sliceMode=false;
                }
                step=43;
            }else if(step==43){
                ClientState.setType(ZoneType.ORES_DEEP);
                ClientState.fillAir(new BlockPos(0,80,100),new ZoneJobs.Bounds(0,80,100,63,95,163));step=44;
            }else if(step==45){
                require(ClientState.status.contains("取消"),"running Air request cancelled through actual protocol");
                require(ClientState.DATA.get(ClientState.dim(),0,80,100)==ZoneType.BREAKABLE_AND_RESET,"cancel keeps prior lower layer");
                require(ClientState.DATA.get(ClientState.dim(),63,95,163)==ZoneType.ENV,"cancel leaves distant upper layer untouched");
                step=16;
            }else if(step==16){
                Files.writeString(mc.gameDirectory.toPath().resolve(airTest?"air-result.json":remote?"bridge-result.json":"smoke-result.json"),"{\"passed\":true,\"version\":\"0.3.0\",\"axiom\":\"6.1.5\",\"remote\":"+remote+",\"renderedFaces\":"+ZoneRenderer.renderedFaces+",\"revision\":"+ClientState.revision+"}");
                LoggerFactory.getLogger("moyu_zones_smoke").info("MOYU_SMOKE_PASS");done=true;
            }
        }catch(Exception|LinkageError error){
            Screenshot.grab(mc.gameDirectory,"zone-failure.png",mc.getMainRenderTarget(),1,message->{});
            done=true;LoggerFactory.getLogger("moyu_zones_smoke").error("MOYU_SMOKE_FAIL step="+step,error);
            try{Files.writeString(mc.gameDirectory.toPath().resolve("smoke-failure.txt"),error.toString());}catch(Exception ignored){}
        }
    }
    private void require(boolean test,String name){
        if(!test)throw new IllegalStateException(name);
        LoggerFactory.getLogger("moyu_zones_smoke").info("MOYU_CHECK_OK: {}",name);
    }
}
