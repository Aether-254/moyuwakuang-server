package it.abnt.moyu.zones.client;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.abnt.moyu.zones.ZoneData;
import it.abnt.moyu.zones.ZoneType;
import it.abnt.moyu.zones.client.mesh.ZoneMesh;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Drawn inside Axiom's callback with its camera and world framebuffer. */
public final class ZoneRenderer {
    private static final int[][] NEIGHBORS={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private record Face(float[] vertices, byte type) {}
    private record Entry(ZoneMesh.View view,List<Face> faces) {}
    private static final Map<String,Map<Long,Entry>> CACHE=new HashMap<>();
    private static final ByteBufferBuilder BUFFER=new ByteBufferBuilder(262144);
    private static final MultiBufferSource.BufferSource SOURCE=MultiBufferSource.immediate(BUFFER);
    private static final RenderType FILL=layer("zone_fill",false,false);
    private static final RenderType XRAY_FILL=layer("zone_xray_fill",false,true);
    private static final RenderType LINES=layer("zone_lines",true,false);
    private static final RenderType XRAY_LINES=layer("zone_xray_lines",true,true);
    public static int renderedFaces;
    public static int rebuiltSections;
    public static long renderedFrames;
    private ZoneRenderer() {}

    private static RenderType layer(String name,boolean lines,boolean xray) {
        RenderPipeline pipeline=RenderPipelines.register(RenderPipeline.builder(lines?RenderPipelines.LINES_SNIPPET:RenderPipelines.DEBUG_FILLED_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("moyu_zones",name))
                .withVertexFormat(lines?RenderPipelines.LINES.getVertexFormat():RenderPipelines.DEBUG_QUADS.getVertexFormat(),lines?VertexFormat.Mode.LINES:VertexFormat.Mode.QUADS)
                .withCull(false).withBlend(BlendFunction.TRANSLUCENT).withDepthWrite(false)
                .withDepthTestFunction(xray?DepthTestFunction.NO_DEPTH_TEST:DepthTestFunction.LEQUAL_DEPTH_TEST).build());
        var setup=RenderSetup.builder(pipeline).bufferSize(262144);
        if(!lines) setup.sortOnUpload();
        return RenderType.create("moyu_zones/"+name,setup.createRenderSetup());
    }

    public static void invalidate(String dim,long[] keys,boolean all) {
        if(all||dim==null) { CACHE.clear();return; }
        var cache=CACHE.get(dim);
        if(cache==null) return;
        for(long key:keys) {
            cache.remove(key);
            for(int[] d:NEIGHBORS) cache.remove(ZoneData.key(ZoneData.keyX(key)+d[0],ZoneData.keyY(key)+d[1],ZoneData.keyZ(key)+d[2]));
        }
    }

    public static void render(String dim,Vec3 camera,PoseStack matrices) {
        renderedFrames++;
        renderedFaces=0;rebuiltSections=0;
        if(!ClientState.overlay) return;
        ZoneMesh.View view=new ZoneMesh.View(ClientState.sliceMode,ClientState.sliceY,ClientState.visibleTypes);
        var cache=CACHE.computeIfAbsent(dim,d->new HashMap<>());
        int cx=(int)Math.floor(camera.x)>>4,cy=(int)Math.floor(camera.y)>>4,cz=(int)Math.floor(camera.z)>>4;
        List<Long> visible=new ArrayList<>();
        for(long k:ClientState.DATA.sections(dim).keySet()) {
            if(Math.abs(ZoneData.keyX(k)-cx)>6||Math.abs(ZoneData.keyZ(k)-cz)>6) continue;
            if(view.slice()?ZoneData.keyY(k)!=Math.floorDiv(view.y(),16):Math.abs(ZoneData.keyY(k)-cy)>6) continue;
            visible.add(k);
        }
        visible.sort(Comparator.comparingDouble(k->distance(k,camera)));
        cache.keySet().removeIf(k->Math.abs(ZoneData.keyX(k)-cx)>8||Math.abs(ZoneData.keyZ(k)-cz)>8);
        for(long key:visible) {
            Entry e=cache.get(key);
            if(e==null||!e.view.equals(view)) {
                if(rebuiltSections>=12) continue;
                List<Face> faces=ZoneMesh.build(ClientState.DATA,dim,key,view).stream().map(q->new Face(q.vertices(),q.type())).toList();
                e=new Entry(view,faces);cache.put(key,e);rebuiltSections++;
            }
        }
        visible.sort(Comparator.<Long>comparingDouble(k->distance(k,camera)).reversed());
        var pose=matrices.last();
        VertexConsumer fill=SOURCE.getBuffer(ClientState.xray?XRAY_FILL:FILL);
        for(long key:visible) {
            Entry e=cache.get(key);if(e==null||!e.view.equals(view)) continue;
            float ox=(float)(ZoneData.keyX(key)*16.0-camera.x),oy=(float)(ZoneData.keyY(key)*16.0-camera.y),oz=(float)(ZoneData.keyZ(key)*16.0-camera.z);
            for(Face f:e.faces) {
                int rgb=ZoneType.byId(f.type).color&0xFFFFFF;
                int alpha=Math.max(0,Math.min(200,ClientState.opacity*255/100));
                for(int i=0;i<4;i++) fill.addVertex(pose,ox+f.vertices[i*3],oy+f.vertices[i*3+1],oz+f.vertices[i*3+2]).setColor(alpha<<24|rgb);
                renderedFaces++;
            }
        }
        SOURCE.endBatch();
        VertexConsumer line=SOURCE.getBuffer(ClientState.xray?XRAY_LINES:LINES);
        for(long key:visible) {
            Entry e=cache.get(key);if(e==null||!e.view.equals(view)) continue;
            float ox=(float)(ZoneData.keyX(key)*16.0-camera.x),oy=(float)(ZoneData.keyY(key)*16.0-camera.y),oz=(float)(ZoneData.keyZ(key)*16.0-camera.z);
            for(Face f:e.faces) for(int i=0;i<4;i++) {
                int j=(i+1)%4; float[] v=f.vertices;
                float dx=v[j*3]-v[i*3],dy=v[j*3+1]-v[i*3+1],dz=v[j*3+2]-v[i*3+2];
                float length=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
                int color=0xB0000000|(ZoneType.byId(f.type).color&0xFFFFFF);
                for(int k:new int[]{i,j}) line.addVertex(pose,ox+v[k*3],oy+v[k*3+1],oz+v[k*3+2]).setColor(color).setNormal(pose,dx/length,dy/length,dz/length).setLineWidth(1.2f);
            }
        }
        SOURCE.endBatch();
    }

    private static double distance(long key,Vec3 camera) {
        double x=ZoneData.keyX(key)*16+8-camera.x,y=ZoneData.keyY(key)*16+8-camera.y,z=ZoneData.keyZ(key)*16+8-camera.z;
        return x*x+y*y+z*z;
    }
}
