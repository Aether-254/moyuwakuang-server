package it.abnt.moyu.zones;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SelectionJobsTest {
    final UUID owner=UUID.randomUUID();
    final String dim="minecraft:overworld";
    final ZoneData data=new ZoneData();
    final ZoneJobs.Bounds world=new ZoneJobs.Bounds(-30_000_000,-64,-30_000_000,30_000_000,319,30_000_000);
    ZoneJobs.Patch patch;
    boolean accepted, valid=true;
    int commits, receipts;
    final ZoneJobs jobs=new ZoneJobs(data,new ZoneJobs.Host(){
        public boolean valid(UUID who,String dimension){return valid;}
        public void progress(UUID who,int request,String text,boolean cancellable){}
        public void receipt(UUID who,int request,boolean ok,int count,String text){accepted=ok;receipts++;}
        public void sync(String dimension,Set<Long> sections){}
    });
    void packet(int part,boolean last,long[] values,byte type){jobs.selection(owner,1,part,last,dim,world,type,true,values,p->{patch=p;commits++;});}
    void drain(){for(int i=0;jobs.busy()&&i<20000;i++)jobs.tick();assertFalse(jobs.busy());assertTrue(accepted);}
    @Test void fiveMillionIrregularSelectionPreservesLabelsAndIsOneUndo() {
        data.set(dim,1,64,1,(byte)3);
        data.set(dim,10,64,1,(byte)3);
        var bounds=new ZoneJobs.Bounds(0,64,0,199,188,199);
        var cursor=new SelectionMask(bounds,(x,y,z)->!(x<8&&y==64&&z<103));
        int part=0;long sent=0;
        while(!cursor.done()){
            long[] packet=cursor.read(Long.MAX_VALUE);
            assertTrue(packet.length<=2600);
            for(int i=0;i<packet.length;i+=65)for(int w=1;w<=64;w++)sent+=Long.bitCount(packet[i+w]);
            packet(part++,cursor.done(),packet,(byte)68);
            assertEquals(0,commits);
        }
        assertEquals(4_999_176,sent);
        drain();assertEquals(1,commits);assertEquals(4_999_175,patch.count());
        assertEquals(ZoneType.ORES_DEEP,data.get(dim,1,64,1));
        assertEquals(ZoneType.ORES_DEEP,data.get(dim,10,64,1));
        assertEquals(ZoneType.ENV,data.get(dim,0,64,0));
        assertEquals(ZoneType.ORES_SHALLOW,data.get(dim,199,188,199));
        data.set(dim,210,188,199,(byte)2);
        jobs.restore(owner,2,patch,false,()->{},()->fail());drain();
        assertEquals(0,data.count(ZoneType.ORES_SHALLOW));assertEquals(2,data.count(ZoneType.ORES_DEEP));
        jobs.restore(owner,3,patch,true,()->{},()->fail());drain();
        assertEquals(4_999_175,data.count(ZoneType.ORES_SHALLOW));assertEquals(1,data.count(ZoneType.BREAKABLE));
    }
    @Test void cancelDuringUploadOrPreparationNeverCommits() {
        var mask=new long[65];mask[0]=ZoneData.key(0,4,0);Arrays.fill(mask,1,65,-1L);
        packet(0,false,mask,(byte)4);assertTrue(jobs.cancel(owner));assertFalse(accepted);assertEquals(0,commits);
        packet(0,true,mask,(byte)4);assertTrue(jobs.cancel(owner));assertFalse(accepted);assertEquals(0,data.count(ZoneType.ORES_SHALLOW));
    }
    @Test void interruptedOrMalformedUploadCannotWriteAnything() {
        var mask=new long[65];mask[0]=ZoneData.key(0,4,0);mask[1]=1;
        packet(0,false,mask,(byte)4);
        assertThrows(IllegalArgumentException.class,()->packet(2,true,new long[0],(byte)4));
        assertFalse(jobs.busy());assertEquals(0,commits);
        packet(0,false,mask,(byte)4);valid=false;jobs.tick();assertFalse(jobs.busy());assertEquals(0,commits);
        valid=true;packet(0,false,mask,(byte)4);for(int i=0;i<601;i++)jobs.tick();
        assertFalse(jobs.busy());assertFalse(accepted);assertEquals(0,data.count(ZoneType.ORES_SHALLOW));
    }
    @Test void negativeCoordinatesAndSingleYKeepTheExactMask() {
        var cursor=new SelectionMask(new ZoneJobs.Bounds(-17,-1,-17,1,-1,1),(x,y,z)->x!=z);
        int part=0;while(!cursor.done()){long[] mask=cursor.read(Long.MAX_VALUE);packet(part++,cursor.done(),mask,(byte)4);}
        drain();assertEquals(19*19-19,patch.count());
        assertEquals(ZoneType.ENV,data.get(dim,-16,-1,-16));
        assertEquals(ZoneType.ORES_SHALLOW,data.get(dim,-16,-1,-15));
        assertEquals(ZoneType.ENV,data.get(dim,-16,0,-15));
    }
}
