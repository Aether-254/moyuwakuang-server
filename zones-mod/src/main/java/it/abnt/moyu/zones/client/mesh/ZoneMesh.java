package it.abnt.moyu.zones.client.mesh;

import it.abnt.moyu.zones.ZoneData;
import java.util.ArrayList;
import java.util.List;

/** Section-local greedy surfaces. Visibility is applied before neighbor occlusion. */
public final class ZoneMesh {
    public record View(boolean slice, int y, int types) {
        public boolean visible(byte type, int worldY) {
            return type > 0 && (types & (1 << type)) != 0 && (!slice || y == worldY);
        }
    }
    public record Quad(int axis, int sign, int plane, int u, int v, int width, int height, byte type) {
        public float[] vertices() {
            int a = (axis + 1) % 3, b = (axis + 2) % 3;
            float[] output = new float[12];
            int[][] offsets = {{0,0},{width,0},{width,height},{0,height}};
            for (int i=0; i<4; i++) {
                int index = sign > 0 ? i : 3-i;
                output[i*3+axis] = plane + sign * .002f;
                output[i*3+a] = u + offsets[index][0];
                output[i*3+b] = v + offsets[index][1];
            }
            return output;
        }
    }
    private ZoneMesh() {}

    public static List<Quad> build(ZoneData data, String dim, long key, View view) {
        int[] origin = {ZoneData.keyX(key)*16,ZoneData.keyY(key)*16,ZoneData.keyZ(key)*16};
        List<Quad> output = new ArrayList<>();
        byte[] section = data.section(dim,key);
        if (section == null || (view.slice && Math.floorDiv(view.y,16) != ZoneData.keyY(key))) return List.of();
        for (int axis=0; axis<3; axis++) for (int sign : new int[]{-1,1}) for (int layer=0; layer<16; layer++) {
            int a=(axis+1)%3, b=(axis+2)%3;
            byte[] mask=new byte[256];
            int[] p=new int[3]; p[axis]=layer;
            for (int v=0;v<16;v++) for (int u=0;u<16;u++) {
                p[a]=u; p[b]=v;
                byte type=section[ZoneData.index(p[0],p[1],p[2])];
                if (!view.visible(type,origin[1]+p[1])) continue;
                int nx=origin[0]+p[0]+(axis==0?sign:0);
                int ny=origin[1]+p[1]+(axis==1?sign:0);
                int nz=origin[2]+p[2]+(axis==2?sign:0);
                byte neighbor=data.get(dim,nx,ny,nz).id;
                if (neighbor==type && view.visible(neighbor,ny)) continue;
                mask[v*16+u]=type;
            }
            for (int v=0;v<16;v++) for (int u=0;u<16;u++) {
                byte type=mask[v*16+u];
                if (type==0) continue;
                int width=1,height=1;
                while (u+width<16 && mask[v*16+u+width]==type) width++;
                outer: while (v+height<16) {
                    for (int x=0;x<width;x++) if (mask[(v+height)*16+u+x]!=type) break outer;
                    height++;
                }
                for (int y=0;y<height;y++) for (int x=0;x<width;x++) mask[(v+y)*16+u+x]=0;
                output.add(new Quad(axis,sign,layer+(sign>0?1:0),u,v,width,height,type));
            }
        }
        return List.copyOf(output);
    }
}
