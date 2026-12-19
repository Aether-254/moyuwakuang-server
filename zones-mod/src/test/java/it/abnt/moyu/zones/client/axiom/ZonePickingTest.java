package it.abnt.moyu.zones.client.axiom;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ZonePickingTest {
    @Test void absentAxiomMouseRayDoesNotCrashTheRenderFrame(){
        assertNull(assertDoesNotThrow(()->ZonePicking.slice(new Vec3(25,36.7,117.7),null,35)));
    }
    @Test void sliceIntersectionUsesBlockCoordinatesAndRejectsInvalidRays(){
        assertEquals(new BlockPos(-1,35,-2),ZonePicking.slice(new Vec3(-.2,40,-1.2),new Vec3(0,-1,0),35));
        assertNull(ZonePicking.slice(new Vec3(0,40,0),new Vec3(1,0,0),35));
        assertNull(ZonePicking.slice(new Vec3(0,40,0),new Vec3(0,1,0),35));
        assertNull(ZonePicking.slice(new Vec3(0,400,0),new Vec3(0,-1,0),35));
    }
    @Test void invalidFloatingPointRayDoesNotSelectTheOrigin(){
        assertNull(ZonePicking.slice(new Vec3(25,36.7,117.7),new Vec3(Double.NaN,-1,0),35));
    }
}
