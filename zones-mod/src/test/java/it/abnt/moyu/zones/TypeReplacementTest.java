package it.abnt.moyu.zones;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TypeReplacementTest {
    final ZoneData data = new ZoneData();
    final UUID owner = UUID.randomUUID();
    final String dim = "minecraft:overworld";
    ZoneJobs.Patch patch;
    String message;
    boolean accepted;
    final ZoneJobs jobs = new ZoneJobs(data, new ZoneJobs.Host() {
        public boolean valid(UUID who, String dimension) { return true; }
        public void progress(UUID who, int request, String text, boolean cancel) {}
        public void receipt(UUID who, int request, boolean ok, int count, String text) { accepted=ok;message=text; }
        public void sync(String dimension, Set<Long> sections) {}
    });
    void finish() {
        for(int i=0;jobs.busy()&&i<2000;i++)jobs.tick();
        assertFalse(jobs.busy());assertTrue(accepted,message);
    }
    void select(ZoneJobs.Bounds bounds, SelectionMask.Contains contains, byte encoded) {
        var mask=new SelectionMask(bounds,contains);
        int part=0;
        while(!mask.done()) {
            long[] packet=mask.read(Long.MAX_VALUE);
            jobs.selection(owner,1,part++,mask.done(),dim,bounds,encoded,true,packet,p->patch=p);
        }
        finish();
    }
    @Test void everySourceDestinationPairPreservesNonmatchingTypes() {
        for(int source=-1;source<=4;source++)for(byte target=0;target<=4;target++)for(byte old=0;old<=4;old++) {
            byte encoded=ZoneJobs.encode(target,source);
            assertEquals(target,ZoneJobs.type(encoded));
            assertEquals(source,ZoneJobs.sourceFilter(encoded));
            assertEquals(source<0||old==source?target:old,ZoneJobs.next(old,encoded,true));
            assertEquals(old==target?0:old,ZoneJobs.next(old,encoded,false));
        }
        assertEquals(68,ZoneJobs.encode((byte)4,0));
    }
    @Test void invalidFiltersAreRejectedInsteadOfBroadeningTheEdit() {
        for(int encoded:new int[]{5,8,48,56,72,96,128,255})
            assertThrows(IllegalArgumentException.class,()->ZoneJobs.next((byte)3,(byte)encoded,true));
        assertThrows(IllegalArgumentException.class,()->ZoneJobs.encode((byte)4,5));
        assertThrows(IllegalArgumentException.class,()->ZoneJobs.encode((byte)4,-2));
    }
    @Test void y34Through43OnlyReplacesDeepAndUndoRedoPreserveOtherLayersAndTypes() {
        byte[] row={0,3,4,1,2};
        for(int y=32;y<=44;y++)for(int x=0;x<row.length;x++)data.set(dim,48+x,y,93,row[x]);
        data.set(dim,53,40,93,(byte)3);
        select(new ZoneJobs.Bounds(48,34,93,53,43,93),(x,y,z)->!(x==53&&y==40),ZoneJobs.encode((byte)4,3));
        assertEquals(10,patch.count());
        assertRows(row,true);
        assertEquals(ZoneType.ORES_DEEP,data.get(dim,53,40,93));
        data.set(dim,54,43,93,(byte)1);
        jobs.restore(owner,2,patch,false,()->{},()->fail());finish();assertRows(row,false);
        jobs.restore(owner,3,patch,true,()->{},()->fail());finish();assertRows(row,true);
        assertEquals(ZoneType.BREAKABLE_AND_RESET,data.get(dim,54,43,93));
    }
    void assertRows(byte[] row,boolean replaced) {
        for(int y=32;y<=44;y++)for(int x=0;x<row.length;x++) {
            byte expected=replaced&&x==1&&y>=34&&y<=43?4:row[x];
            assertEquals(expected,data.get(dim,48+x,y,93).id,"x="+(48+x)+", y="+y);
        }
    }
    @Test void sourceIsEvaluatedAgainstAuthoritativeDataAndNoMatchExplainsZero() {
        data.set(dim,49,43,93,(byte)1);
        select(new ZoneJobs.Bounds(49,43,93,49,43,93),(x,y,z)->true,ZoneJobs.encode((byte)4,3));
        assertEquals(0,patch.count());assertEquals(ZoneType.BREAKABLE_AND_RESET,data.get(dim,49,43,93));
        assertTrue(message.contains("原类型"));
    }
    @Test void airTraversalCrossesOtherTypesButOnlyChangesTheRequestedSource() {
        for(int x=0;x<=4;x++)data.set(dim,x,43,0,(byte)x);
        var world=new ZoneJobs.World() {
            public boolean loaded(int x,int z){return true;}
            public boolean air(int x,int y,int z){return true;}
        };
        jobs.fill(owner,1,dim,world,new ZoneJobs.Bounds(0,43,0,4,43,0),0,43,0,
                ZoneJobs.encode((byte)4,3),true,p->patch=p);
        finish();assertEquals(1,patch.count());
        for(int x=0;x<=4;x++)assertEquals(x==3?4:x,data.get(dim,x,43,0).id);
    }
    @Test void changingSourceFilterMidUploadRejectsWholeOperation() {
        data.set(dim,0,34,0,(byte)3);
        var bounds=new ZoneJobs.Bounds(0,34,0,1,43,1);
        jobs.selection(owner,1,0,false,dim,bounds,ZoneJobs.encode((byte)4,3),true,new long[0],p->fail());
        assertThrows(IllegalArgumentException.class,()->jobs.selection(owner,1,1,true,dim,bounds,
                ZoneJobs.encode((byte)4,1),true,new long[0],p->fail()));
        assertFalse(jobs.busy());assertEquals(ZoneType.ORES_DEEP,data.get(dim,0,34,0));
    }
}
