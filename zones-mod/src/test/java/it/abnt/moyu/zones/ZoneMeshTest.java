package it.abnt.moyu.zones;

import it.abnt.moyu.zones.client.mesh.ZoneMesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ZoneMeshTest {
    private final String dim="minecraft:overworld";
    private final ZoneData data=new ZoneData();
    private void cube(int x0,int y0,int z0,int x1,int y1,int z1) {
        for(int y=y0;y<=y1;y++) for(int z=z0;z<=z1;z++) for(int x=x0;x<=x1;x++) data.set(dim,x,y,z,(byte)4);
    }
    @Test void solidSectionMergesToSixFaces() {
        cube(0,64,0,15,79,15);
        assertEquals(6,ZoneMesh.build(data,dim,ZoneData.key(0,4,0),new ZoneMesh.View(false,0,30)).size());
    }
    @Test void singleYRevealsBuriedLayerWithoutDeletingZones() {
        cube(0,64,0,15,79,15);
        var mesh=ZoneMesh.build(data,dim,ZoneData.key(0,4,0),new ZoneMesh.View(true,70,30));
        assertEquals(6,mesh.size());
        assertTrue(mesh.stream().anyMatch(q->q.axis()==1&&q.plane()==6&&q.sign()==-1));
        assertTrue(mesh.stream().anyMatch(q->q.axis()==1&&q.plane()==7&&q.sign()==1));
        assertEquals(4096,data.count(ZoneType.ORES_SHALLOW));
    }
    @Test void neighborSectionHidesInternalSeamAcrossNegativeCoordinates() {
        cube(-16,64,0,15,79,15);
        assertEquals(5,ZoneMesh.build(data,dim,ZoneData.key(-1,4,0),new ZoneMesh.View(false,0,30)).size());
        assertEquals(5,ZoneMesh.build(data,dim,ZoneData.key(0,4,0),new ZoneMesh.View(false,0,30)).size());
    }
    @Test void typeFilterAndDeletedSectionProduceNoStaleFaces() {
        data.set(dim,1,64,1,(byte)4);
        assertEquals(6,ZoneMesh.build(data,dim,ZoneData.key(0,4,0),new ZoneMesh.View(false,0,30)).size());
        assertTrue(ZoneMesh.build(data,dim,ZoneData.key(0,4,0),new ZoneMesh.View(false,0,2)).isEmpty());
        data.putSection(dim,ZoneData.key(0,4,0),null);
        assertTrue(ZoneMesh.build(data,dim,ZoneData.key(0,4,0),new ZoneMesh.View(false,0,30)).isEmpty());
    }
}
