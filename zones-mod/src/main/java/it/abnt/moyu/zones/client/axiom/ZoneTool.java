package it.abnt.moyu.zones.client.axiom;

import com.mojang.blaze3d.vertex.PoseStack;
import com.moulberry.axiom.clipboard.Selection;
import com.moulberry.axiom.editor.EditorUI;
import com.moulberry.axiom.render.AxiomWorldRenderContext;
import com.moulberry.axiom.render.renderable.BoundingBoxStyle;
import com.moulberry.axiom.render.renderable.RenderableBoundingBox;
import com.moulberry.axiomclientapi.CustomTool;
import com.moulberry.axiomclientapi.Effects;
import com.moulberry.axiomclientapi.regions.BooleanRegion;
import imgui.moulberry92.ImGui;
import imgui.moulberry92.type.ImInt;
import it.abnt.moyu.zones.ZoneType;
import it.abnt.moyu.zones.ZoneJobs;
import it.abnt.moyu.zones.SelectionMask;
import com.moulberry.axiom.clipboard.SelectionBuffer;
import it.abnt.moyu.zones.client.ClientState;
import it.abnt.moyu.zones.client.ZoneRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** An Axiom-native tool: the editor owns input, docking, camera and preview effects. */
public final class ZoneTool implements CustomTool {
    public enum Mode {
        BOX("Moyu Zone Box","区域框选"), BRUSH("Moyu Zone Brush","区域笔刷"),
        ERASER("Moyu Zone Eraser","区域橡皮"), PICKER("Moyu Zone Picker","类型吸管"), AIR("Moyu Zone Air","连通空气");
        public final String title,label;
        Mode(String title,String label){this.title=title;this.label=label;}
    }
    static final List<ZoneTool> instances=new ArrayList<>();
    private final Mode mode;
    private final RenderableBoundingBox boxPreview=new RenderableBoundingBox();
    private final BooleanRegion strokePreview=AxiomZones.regions.createBoolean();
    private final BooleanRegion cursorPreview=AxiomZones.regions.createBoolean();
    private final Set<Long> stroke=new LinkedHashSet<>();
    private final int[] radius={2};
    private BlockPos cornerA,cornerB,hover,lastStamp,airSeed;
    private boolean drawing;
    private boolean overflow;
    private int cursorRadius=-1;
    private boolean cursorSlice;
    private int[] minCoords={0,64,0},maxCoords={0,64,0};
    private int countedRevision=-1;
    private final long[] counts=new long[5];
    private int airRangeMode;
    private final int[] airMinY={-64},airMaxY={64};
    private final int[] airMin={-64,-64,-64},airMax={64,64,64};

    ZoneTool(Mode mode){this.mode=mode;instances.add(this);}
    @Override public String name(){return mode.title;}
    @Override public void reset(){
        cornerA=null;cornerB=null;airSeed=null;lastStamp=null;drawing=false;overflow=false;
        stroke.clear();strokePreview.clear();boxPreview.clear();
    }

    private boolean canStart(){
        if(!ClientState.creativeSession()) {ClientState.feedback("需要创造模式才能标注",true);return false;}
        return true;
    }

    @Override public boolean callUseTool(){
        if(!canStart()||!EditorUI.isMainFrameHovered()) return true;
        if(mode==Mode.AIR){
            airSeed=pickAirSeed(Minecraft.getInstance().gameRenderer.getMainCamera());
            if(airSeed==null){ClientState.feedback("未选到空气起点；请点击墙面，或让视线与当前 Y 层相交",true);return true;}
            String error=airSeedError();
            ClientState.feedback(error==null?"空气起点 "+coordinates(airSeed)+"，按 Enter 标注连通空气":error,error!=null);
            return true;
        }
        BlockPos target=pick(Minecraft.getInstance().gameRenderer.getMainCamera());
        if(target==null) {ClientState.feedback("未命中方块或当前 Y 平面",false);return true;}
        switch(mode){
            case BOX -> {
                if(cornerA==null||cornerB!=null){reset();cornerA=target;}
                else {cornerB=target;updateCoordinates();}
            }
            case PICKER -> {
                ZoneType type=ClientState.DATA.get(ClientState.dim(),target.getX(),target.getY(),target.getZ());
                ClientState.setType(type);ClientState.feedback("已拾取类型："+ClientState.label(type),false);
            }
            case AIR -> throw new IllegalStateException("Air selection handled above");
            case BRUSH,ERASER -> {drawing=true;lastStamp=null;stamp(target);}
        }
        return true;
    }

    private BlockPos pick(Camera camera){
        if(ClientState.sliceMode){
            Vec3 direction=AxiomZones.tools.getLookDirection(),origin=camera.position();
            return ZonePicking.slice(origin,direction,ClientState.sliceY);
        }
        var hit=AxiomZones.tools.raycastBlock();
        return hit==null||hit.getType()==HitResult.Type.MISS?null:hit.getBlockPos().immutable();
    }

    private BlockPos pickAirSeed(Camera camera){
        if(ClientState.sliceMode)return pick(camera);
        var hit=AxiomZones.tools.raycastBlock();
        return hit==null||hit.getType()!=HitResult.Type.BLOCK?null:hit.getBlockPos().relative(hit.getDirection());
    }

    private String airSeedError(){
        var level=Minecraft.getInstance().level;
        if(level==null||airSeed==null)return "请先右键选择一个空气起点";
        if(airSeed.getY()<level.getMinY()||airSeed.getY()>level.getMaxY())return "起点 "+coordinates(airSeed)+" 超出世界高度";
        try{if(!airBounds().contains(airSeed.getX(),airSeed.getY(),airSeed.getZ()))return "起点 "+coordinates(airSeed)+" 不在设置的作用范围内";}
        catch(IllegalArgumentException error){return error.getMessage();}
        if(!level.hasChunkAt(airSeed))return "起点 "+coordinates(airSeed)+" 所在区块尚未加载";
        var block=level.getBlockState(airSeed);
        return block.isAir()?null:"起点 "+coordinates(airSeed)+" 是 "+BuiltInRegistries.BLOCK.getKey(block.getBlock())+"，需要选中一个空气格";
    }

    private ZoneJobs.Bounds airBounds(){
        var level=Minecraft.getInstance().level;
        int minY=level.getMinY(),maxY=level.getMaxY();
        int minX=-30_000_000,minZ=-30_000_000,maxX=30_000_000,maxZ=30_000_000;
        if(airRangeMode==1||airRangeMode==2)maxY=Math.min(maxY,airMaxY[0]);
        if(airRangeMode==2)minY=Math.max(minY,airMinY[0]);
        if(airRangeMode==3){minX=airMin[0];minY=Math.max(minY,airMin[1]);minZ=airMin[2];maxX=airMax[0];maxY=Math.min(maxY,airMax[1]);maxZ=airMax[2];}
        if(ClientState.sliceMode){minY=Math.max(minY,ClientState.sliceY);maxY=Math.min(maxY,ClientState.sliceY);}
        return new ZoneJobs.Bounds(minX,minY,minZ,maxX,maxY,maxZ);
    }

    private static String coordinates(BlockPos position){
        return "("+position.getX()+", "+position.getY()+", "+position.getZ()+")";
    }

    private void stamp(BlockPos p){
        if(overflow)return;
        if(lastStamp!=null){
            int steps=Math.max(Math.abs(p.getX()-lastStamp.getX()),Math.max(Math.abs(p.getY()-lastStamp.getY()),Math.abs(p.getZ()-lastStamp.getZ())));
            if(steps<=256) for(int i=1;i<steps;i++) {
                double t=(double)i/steps;
                stampAt(new BlockPos((int)Math.round(lastStamp.getX()+(p.getX()-lastStamp.getX())*t),(int)Math.round(lastStamp.getY()+(p.getY()-lastStamp.getY())*t),(int)Math.round(lastStamp.getZ()+(p.getZ()-lastStamp.getZ())*t)));
            }
        }
        stampAt(p);lastStamp=p;
    }

    private void stampAt(BlockPos center){
        int r=radius[0];
        for(int dy=ClientState.sliceMode?0:-r;dy<=(ClientState.sliceMode?0:r);dy++) for(int dz=-r;dz<=r;dz++) for(int dx=-r;dx<=r;dx++){
            if(dx*dx+dy*dy+dz*dz>r*r)continue;
            BlockPos p=center.offset(dx,dy,dz);
            var level=Minecraft.getInstance().level;
            if(level==null||p.getY()<level.getMinY()||p.getY()>level.getMaxY())continue;
            if(stroke.size()>=ClientState.MAX_STROKE&&!stroke.contains(p.asLong())){overflow=true;drawing=false;ClientState.feedback("笔画超过 200,000 格，已停止；清除后缩小范围",true);return;}
            if(stroke.add(p.asLong()))strokePreview.add(p.getX(),p.getY(),p.getZ());
        }
    }

    @Override public boolean callConfirm(){
        if(!canStart())return true;
        if(ClientState.pendingCount()>0){ClientState.feedback("上一笔仍在等待服务端确认",false);return true;}
        if(overflow){ClientState.feedback("笔画已超限，请清除后重新标注",true);return true;}
        if(mode==Mode.BOX&&cornerA!=null&&cornerB!=null){
            ClientState.box(minCoords[0],minCoords[1],minCoords[2],maxCoords[0],maxCoords[1],maxCoords[2]);reset();
        }else if(!stroke.isEmpty()){
            ClientState.positions(stroke,mode==Mode.ERASER?ZoneType.ENV:ClientState.type(),mode==Mode.ERASER||ClientState.include,mode==Mode.ERASER?-1:ClientState.sourceFilter());reset();
        }else if(mode==Mode.AIR&&airSeed!=null){
            String error=airSeedError();
            if(error!=null){ClientState.feedback(error,true);return true;}
            var level=Minecraft.getInstance().level;
            if(level!=null)ClientState.fillAir(airSeed,airBounds());
        }else ClientState.feedback("先用右键建立标注预览",false);
        return true;
    }
    @Override public boolean callDelete(){reset();ClientState.feedback("已清除未提交预览",false);return true;}

    @Override public void render(Camera camera,float delta,long time,PoseStack pose,Matrix4f projection){
        if(Minecraft.getInstance().level==null)return;
        hover=EditorUI.isMainFrameHovered()?pick(camera):null;
        if(drawing){
            if(!AxiomZones.tools.isMouseDown(GLFW.GLFW_MOUSE_BUTTON_RIGHT)) {drawing=false;lastStamp=null;}
            else if(hover!=null)stamp(hover);
        }
        ZoneRenderer.render(ClientState.dim(),camera.position(),pose);
        int effects=mode==Mode.ERASER||!ClientState.include?Effects.RED|Effects.OUTLINE:Effects.BLUE|Effects.OUTLINE;
        if(!stroke.isEmpty())strokePreview.render(camera,Vec3.ZERO,pose,projection,time,effects);
        var rc=new AxiomWorldRenderContext(camera,delta,pose,projection);
        if(mode==Mode.BOX&&cornerA!=null){
            BlockPos end=cornerB==null?(hover==null?cornerA:hover):cornerB;
            int color=ClientState.include?0xFFE4F6FF:0xFFFF6575;
            boxPreview.render(rc,new BoundingBoxStyle(2f,color,false,effects,0x1AFFFFFF),
                    Math.min(cornerA.getX(),end.getX()),Math.min(cornerA.getY(),end.getY()),Math.min(cornerA.getZ(),end.getZ()),
                    Math.max(cornerA.getX(),end.getX()),Math.max(cornerA.getY(),end.getY()),Math.max(cornerA.getZ(),end.getZ()));
        }else if(hover!=null&&(mode==Mode.BRUSH||mode==Mode.ERASER)){
            if(cursorRadius!=radius[0]||cursorSlice!=ClientState.sliceMode){
                cursorPreview.clear();cursorRadius=radius[0];cursorSlice=ClientState.sliceMode;
                int r=radius[0];
                for(int y=cursorSlice?0:-r;y<=(cursorSlice?0:r);y++)for(int z=-r;z<=r;z++)for(int x=-r;x<=r;x++)
                    if(x*x+y*y+z*z<=r*r)cursorPreview.add(x,y,z);
            }
            cursorPreview.render(camera,Vec3.atLowerCornerOf(hover),pose,projection,time,effects);
        }else if(airSeed!=null){
            int color=airSeedError()==null?0xFF64E6AE:0xFFFF6575;
            // Axiom's integer overload includes both end blocks; equal ends draw one voxel.
            boxPreview.render(rc,new BoundingBoxStyle(2f,color,false,Effects.OUTLINE,0),airSeed.getX(),airSeed.getY(),airSeed.getZ(),airSeed.getX(),airSeed.getY(),airSeed.getZ());
        }
    }

    private void updateCoordinates(){
        minCoords=new int[]{Math.min(cornerA.getX(),cornerB.getX()),Math.min(cornerA.getY(),cornerB.getY()),Math.min(cornerA.getZ(),cornerB.getZ())};
        maxCoords=new int[]{Math.max(cornerA.getX(),cornerB.getX()),Math.max(cornerA.getY(),cornerB.getY()),Math.max(cornerA.getZ(),cornerB.getZ())};
    }

    private void applyAxiomSelection(){
        var selection=Selection.getSelectionBuffer();
        if(selection.isEmpty()){ClientState.feedback("Axiom 当前没有选区",true);return;}
        var level=Minecraft.getInstance().level;if(level==null)return;
        var min=selection.min();var max=selection.max();
        int minY=Math.max(min.getY(),level.getMinY()),maxY=Math.min(max.getY(),level.getMaxY());
        if(ClientState.sliceMode){minY=Math.max(minY,ClientState.sliceY);maxY=Math.min(maxY,ClientState.sliceY);}
        if(minY>maxY){ClientState.feedback("当前作用层没有选中的格子",false);return;}
        try {
            var bounds=new ZoneJobs.Bounds(min.getX(),minY,min.getZ(),max.getX(),maxY,max.getZ());
            SelectionMask cursor;
            if(selection instanceof SelectionBuffer.Set set){
                // Snapshot compressed bits, so edits to Axiom's selection cannot alter an upload in progress.
                var snapshot=set.selectionRegion.copyPositionSet();
                var keys=new it.unimi.dsi.fastutil.longs.LongArrayList();
                snapshot.forEachChunk((x,y,z,bits)->keys.add(it.abnt.moyu.zones.ZoneData.key(x,y,z)));
                cursor=new SelectionMask(bounds,snapshot::contains,keys.iterator());
            }else if(selection instanceof SelectionBuffer.AABB){
                cursor=new SelectionMask(bounds,(x,y,z)->true);
            }else {ClientState.feedback("不支持的 Axiom 选区类型，请更新集成适配器",true);return;}
            ClientState.selection(cursor,mode==Mode.ERASER?ZoneType.ENV:ClientState.type(),mode==Mode.ERASER||ClientState.include,mode==Mode.ERASER?-1:ClientState.sourceFilter());
        }catch(IllegalArgumentException error){ClientState.feedback(error.getMessage(),true);}
    }

    @Override public void displayImguiOptions(){
        ImGui.text("MOYU ZONES  0.3.2 / "+mode.label);
        ImGui.textWrapped("右键预览 · Enter 应用 · Delete 清除预览");
        ImGui.separatorText("区域类型");
        if(countedRevision!=ClientState.revision){
            countedRevision=ClientState.revision;java.util.Arrays.fill(counts,0);
            for(byte[] section:ClientState.DATA.sections(ClientState.dim()).values())for(byte type:section)if(type>=0&&type<5)counts[type]++;
        }
        for(ZoneType type:ZoneType.values()){
            if(type!=ZoneType.ENV){
                boolean visible=(ClientState.visibleTypes&(1<<type.id))!=0;
                if(ImGui.checkbox("##visible"+type.id,visible))ClientState.visibleTypes^=1<<type.id;
                ImGui.sameLine();
            }
            int c=type.color;
            if(type!=ZoneType.ENV){ImGui.colorButton("##color"+type.id,(c>>16&255)/255f,(c>>8&255)/255f,(c&255)/255f,1f);ImGui.sameLine();}
            if(ImGui.radioButton(ClientState.label(type)+"##type"+type.id,ClientState.type()==type))ClientState.setType(type);
            if(type!=ZoneType.ENV){ImGui.sameLine();ImGui.text(" "+counts[type.id]);}
        }
        ImGui.beginDisabled(mode==Mode.ERASER);
        if(ImGui.radioButton("覆盖为选中类型",ClientState.include&&ClientState.sourceFilter()<0))ClientState.setSourceFilter(-1);
        if(ImGui.radioButton("仅补未标注（保留已有类型）",ClientState.include&&ClientState.onlyEmpty))ClientState.setSourceFilter(0);
        if(ImGui.radioButton("只覆盖指定类型",ClientState.include&&ClientState.sourceFilter()>0))ClientState.setSourceFilter(ZoneType.ORES_DEEP.id);
        if(ClientState.include&&ClientState.sourceFilter()>0){
            ZoneType source=ZoneType.byId((byte)ClientState.sourceFilter());
            if(ImGui.beginCombo("原类型",ClientState.label(source))){
                for(ZoneType type:ZoneType.values())if(type!=ZoneType.ENV){
                    if(ImGui.selectable(ClientState.label(type)+"##source"+type.id,type==source))ClientState.setSourceFilter(type.id);
                }
                ImGui.endCombo();
            }
            ImGui.textWrapped("仅将「"+ClientState.label(ZoneType.byId((byte)ClientState.sourceFilter()))+"」改为「"+ClientState.label(ClientState.type())+"」，其余标注保持不变");
        }
        if(ImGui.radioButton("仅移除选中类型",!ClientState.include)){ClientState.setSourceFilter(-1);ClientState.include=false;}
        ImGui.endDisabled();
        if(mode==Mode.ERASER)ImGui.textWrapped("橡皮始终恢复为环境类型，不改动真实方块");
        ImGui.separatorText("显示与作用层");
        if(ImGui.checkbox("区域显示",ClientState.overlay))ClientState.overlay=!ClientState.overlay;
        if(ImGui.checkbox("穿透地形显示",ClientState.xray))ClientState.xray=!ClientState.xray;
        int[] alpha={ClientState.opacity};if(ImGui.sliderInt("透明度",alpha,5,65))ClientState.opacity=alpha[0];
        if(ImGui.checkbox("仅单层 Y（显示 + 标注）",ClientState.sliceMode)){ClientState.sliceMode=!ClientState.sliceMode;reset();}
        var level=Minecraft.getInstance().level;
        if(level!=null){
            ImInt y=new ImInt(ClientState.sliceY);
            if(ImGui.inputInt("Y",y,1,10)){ClientState.sliceY=Math.max(level.getMinY(),Math.min(level.getMaxY(),y.get()));reset();}
            if(ImGui.button("Y = 脚下")){ClientState.sliceY=Minecraft.getInstance().player.getBlockY()-1;reset();}
            ImGui.sameLine();if(ImGui.button("Y = 指向方块")){
                var hit=AxiomZones.tools.raycastBlock();if(hit!=null){ClientState.sliceY=hit.getBlockPos().getY();reset();}
            }
        }
        ImGui.textWrapped(ClientState.sliceMode?"单层模式在固定 Y 平面取点，不受上方实心方块遮挡":"体积模式沿实际方块表面取点");
        if(mode==Mode.BRUSH||mode==Mode.ERASER){
            if(ImGui.sliderInt("半径",radius,0,16)){drawing=false;lastStamp=null;}
            ImGui.text("待提交 "+stroke.size()+" / "+ClientState.MAX_STROKE+" 格");
        }
        if(mode==Mode.BOX&&cornerA!=null&&cornerB!=null){
            boolean minimumChanged=ImGui.inputInt3("最小 XYZ",minCoords);
            boolean maximumChanged=ImGui.inputInt3("最大 XYZ",maxCoords);
            if(minimumChanged||maximumChanged){
                if(level!=null){minCoords[1]=Math.max(level.getMinY(),Math.min(level.getMaxY(),minCoords[1]));maxCoords[1]=Math.max(level.getMinY(),Math.min(level.getMaxY(),maxCoords[1]));}
                if(ClientState.sliceMode)minCoords[1]=maxCoords[1]=ClientState.sliceY;
                cornerA=new BlockPos(minCoords[0],minCoords[1],minCoords[2]);cornerB=new BlockPos(maxCoords[0],maxCoords[1],maxCoords[2]);updateCoordinates();
            }
            long volume=((long)maxCoords[0]-minCoords[0]+1)*((long)maxCoords[1]-minCoords[1]+1)*((long)maxCoords[2]-minCoords[2]+1);
            ImGui.text("选区体积 "+volume+" 格");
        }
        if(mode==Mode.AIR){
            ImGui.separatorText("空气填充边界");
            if(ImGui.radioButton("不限范围（已加载区块）",airRangeMode==0))airRangeMode=0;
            if(ImGui.radioButton("指定 Y 以下（包含该层）",airRangeMode==1))airRangeMode=1;
            if(ImGui.radioButton("指定 Y 区间",airRangeMode==2))airRangeMode=2;
            if(ImGui.radioButton("自定义 XYZ 范围",airRangeMode==3))airRangeMode=3;
            if(airRangeMode==1||airRangeMode==2){
                if(airRangeMode==2){ImInt value=new ImInt(airMinY[0]);if(ImGui.inputInt("最小 Y",value))airMinY[0]=value.get();}
                ImInt value=new ImInt(airMaxY[0]);if(ImGui.inputInt("最大 Y",value))airMaxY[0]=value.get();
            }
            if(airRangeMode==3){ImGui.inputInt3("范围最小 XYZ",airMin);ImGui.inputInt3("范围最大 XYZ",airMax);}
            ImGui.textWrapped("右键点击墙面，选择墙前一个空气格；绿框有效，红框不可填充。只显示起点，Enter 后计算连通范围");
            if(airSeed!=null){
                ImGui.text("起点 XYZ "+coordinates(airSeed)+" · 1 x 1 x 1");
                String error=airSeedError();
                if(error!=null)ImGui.textWrapped(error);
                else ImGui.text("起点区域："+ClientState.label(ClientState.DATA.get(ClientState.dim(),airSeed.getX(),airSeed.getY(),airSeed.getZ())));
            }
            ImGui.textWrapped("没有格数上限；在边界内分批扫描。仅处理已加载区块，完成前可取消且不留部分标注。单层模式会与上述范围取交集");
            ImGui.textWrapped("以上范围不随 Axiom 选区自动变化；需要盒状边界请填写 XYZ");
        }
        if(ClientState.jobRunning){
            ImGui.beginDisabled(!ClientState.jobCancellable);
            if(ImGui.button("取消正在处理的区域任务"))ClientState.cancelJob();
            ImGui.endDisabled();
        }
        ImGui.separator();
        ImGui.beginDisabled(ClientState.pendingCount()>0);
        if(ImGui.button("应用预览 [Enter]"))callConfirm();ImGui.sameLine();
        if(ImGui.button("清除预览"))callDelete();
        if(ImGui.button("标注 Axiom 当前选区"))applyAxiomSelection();
        ImGui.textWrapped("Axiom 选区与框选分批处理，保留真实形状；支持取消，整次操作可一次撤销");
        if(ImGui.button("区域撤销"))ClientState.undo(false);ImGui.sameLine();
        if(ImGui.button("区域重做"))ClientState.undo(true);
        ImGui.endDisabled();
        if(ImGui.button("重新同步区域"))ClientState.resync();
        ImGui.separator();
        ImGui.textColored(ClientState.statusError?1f:.45f,ClientState.statusError?.4f:.9f,.65f,1f,ClientState.status);
        ImGui.text("同步 #"+ClientState.revision+"  等待 "+ClientState.pendingCount()+"  面片 "+ZoneRenderer.renderedFaces);
        ImGui.textWrapped("区域标注保存在 moyu/zones.dat；这里不替换矿石，也不修改地形");
    }
}
