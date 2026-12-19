package it.abnt.moyu.zones.client.axiom;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Mouse ray intersection with the middle of a block layer. */
public final class ZonePicking {
    private ZonePicking() {}

    public static BlockPos slice(Vec3 origin, Vec3 direction, int y) {
        if(!finite(origin)||!finite(direction))return null;
        if(Math.abs(direction.y)<1e-7)return null;
        double distance=(y+.5-origin.y)/direction.y;
        if(distance<0||distance>256)return null;
        Vec3 hit=origin.add(direction.scale(distance));
        return new BlockPos((int)Math.floor(hit.x),y,(int)Math.floor(hit.z));
    }

    private static boolean finite(Vec3 vector) {
        return vector!=null&&Double.isFinite(vector.x)&&Double.isFinite(vector.y)&&Double.isFinite(vector.z);
    }
}
