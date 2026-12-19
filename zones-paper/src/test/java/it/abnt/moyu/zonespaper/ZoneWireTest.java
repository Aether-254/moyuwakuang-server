package it.abnt.moyu.zonespaper;

import org.junit.jupiter.api.Test;
import java.io.*;
import static org.junit.jupiter.api.Assertions.*;

class ZoneWireTest {
    @Test void sourceFilteredSelectionPreservesFilterThroughPaperWire() throws IOException {
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        ZoneWire.varInt(out,21);ZoneWire.varInt(out,0);out.writeBoolean(true);ZoneWire.varInt(out,10);
        out.writeByte(it.abnt.moyu.zones.ZoneJobs.encode((byte)4,3));out.writeBoolean(true);
        ZoneWire.varInt(out,0);ZoneWire.varInt(out,0);
        var request=ZoneWire.decode(bytes.toByteArray());
        assertEquals(4,it.abnt.moyu.zones.ZoneJobs.type(request.type()));
        assertEquals(3,it.abnt.moyu.zones.ZoneJobs.sourceFilter(request.type()));
        for(byte existing=0;existing<=4;existing++)
            assertEquals(existing==3?4:existing,it.abnt.moyu.zones.ZoneJobs.next(existing,request.type(),true));
    }
    @Test void fullSelectionPacketAndUploadAckFitMinecraftPayload() throws IOException {
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        ZoneWire.varInt(out,20);ZoneWire.varInt(out,37);out.writeBoolean(false);ZoneWire.varInt(out,10);out.writeByte(68);out.writeBoolean(true);
        ZoneWire.varInt(out,0);ZoneWire.varInt(out,2600);
        for(int i=0;i<2600;i++)out.writeLong(i%65==0?i:-1L);
        assertTrue(bytes.size()<32766);
        var request=ZoneWire.decode(bytes.toByteArray());
        assertEquals(10,request.kind());assertEquals(37,request.part());assertEquals(2600,request.positions().length);assertFalse(request.last());
        var ack=new DataInputStream(new ByteArrayInputStream(ZoneWire.receipt(20,true,-3,"Received")));
        assertEquals(20,ZoneWire.varInt(ack));assertTrue(ack.readBoolean());assertEquals(-3,ZoneWire.varInt(ack));
    }
    @Test void signedMinecraftPositionsRoundTrip(){
        for(int x:new int[]{-30_000_000,-17,-1,0,16,30_000_000})for(int y:new int[]{-64,0,319})for(int z:new int[]{-30_000_000,-1,0,30_000_000}){
            long packed=ZoneWire.pack(x,y,z);
            assertEquals(x,ZoneWire.x(packed));assertEquals(y,ZoneWire.y(packed));assertEquals(z,ZoneWire.z(packed));
        }
    }
    @Test void negativeBoxCoordinatesDecodeFromFabricWire() throws IOException {
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        ZoneWire.varInt(out,17);ZoneWire.varInt(out,0);out.writeBoolean(true);ZoneWire.varInt(out,1);out.writeByte(4);out.writeBoolean(true);
        int[] coords={-20,-64,-2,16,80,4};ZoneWire.varInt(out,coords.length);
        for(int coordinate:coords)ZoneWire.varInt(out,coordinate);
        ZoneWire.varInt(out,0);
        var request=ZoneWire.decode(bytes.toByteArray());
        assertEquals(17,request.id());assertArrayEquals(coords,request.ints());assertEquals(4,request.type());
        out.writeByte(1);assertThrows(IOException.class,()->ZoneWire.decode(bytes.toByteArray()));
    }
    @Test void malformedLengthsAndTruncatedVarIntsAreRejected(){
        assertThrows(IOException.class,()->ZoneWire.decode(new byte[]{(byte)0x80}));
        assertThrows(IOException.class,()->ZoneWire.varInt(new DataInputStream(new ByteArrayInputStream(new byte[]{-1,-1,-1,-1,-1,0}))));
    }
    @Test void boundedAirAndOnlyEmptyFlagRoundTrip() throws IOException {
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        ZoneWire.varInt(out,19);ZoneWire.varInt(out,0);out.writeBoolean(true);ZoneWire.varInt(out,8);out.writeByte(68);out.writeBoolean(true);
        int[] coords={-12,34,63,-30_000_000,-64,-30_000_000,30_000_000,45,30_000_000};
        ZoneWire.varInt(out,coords.length);for(int coordinate:coords)ZoneWire.varInt(out,coordinate);ZoneWire.varInt(out,0);
        var request=ZoneWire.decode(bytes.toByteArray());
        assertEquals(8,request.kind());assertEquals(68,request.type());assertArrayEquals(coords,request.ints());
        var receipt=new DataInputStream(new ByteArrayInputStream(ZoneWire.receipt(19,true,-1,"Scanning")));
        assertEquals(19,ZoneWire.varInt(receipt));assertTrue(receipt.readBoolean());assertEquals(-1,ZoneWire.varInt(receipt));
    }
}
