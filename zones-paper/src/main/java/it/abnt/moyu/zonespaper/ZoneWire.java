package it.abnt.moyu.zonespaper;

import java.io.*;
import java.nio.charset.StandardCharsets;

/** Exact Fabric request_v2/receipt_v2/sync payload encoding, without Minecraft classes. */
public final class ZoneWire {
    public record Request(int id, int part, boolean last, int kind, byte type, boolean include, int[] ints, long[] positions) {}
    private ZoneWire() {}

    public static Request decode(byte[] message) throws IOException {
        if (message.length > 32766) throw new IOException("Packet too large");
        var in = new DataInputStream(new ByteArrayInputStream(message));
        int id = varInt(in), part = varInt(in);
        boolean last = in.readBoolean();
        int kind = varInt(in);
        byte type = in.readByte();
        boolean include = in.readBoolean();
        int[] ints = new int[length(in, 9)];
        for (int i = 0; i < ints.length; i++) ints[i] = varInt(in);
        long[] positions = new long[length(in, 4096)];
        for (int i = 0; i < positions.length; i++) positions[i] = in.readLong();
        if (in.available() != 0 || part < 0) throw new IOException("Invalid packet framing");
        return new Request(id, part, last, kind, type, include, ints, positions);
    }

    private static int length(DataInputStream in, int max) throws IOException {
        int length = varInt(in);
        if (length < 0 || length > max) throw new IOException("Invalid array length");
        return length;
    }

    public static int varInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int i = 0; i < 5; i++) {
            int b = in.readUnsignedByte();
            value |= (b & 127) << (i * 7);
            if ((b & 128) == 0) return value;
        }
        throw new IOException("VarInt too long");
    }

    public static void varInt(DataOutputStream out, int value) throws IOException {
        while ((value & ~127) != 0) { out.writeByte(value & 127 | 128); value >>>= 7; }
        out.writeByte(value);
    }

    public static void string(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        varInt(out, bytes.length); out.write(bytes);
    }

    public static byte[] receipt(int id, boolean accepted, int changed, String message) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        varInt(out, id); out.writeBoolean(accepted); varInt(out, changed); string(out, message);
        return bytes.toByteArray();
    }

    public static long pack(int x, int y, int z) { return ((long)x & 0x3FFFFFFL) << 38 | ((long)z & 0x3FFFFFFL) << 12 | y & 0xFFFL; }
    public static int x(long pos) { return (int)(pos >> 38); }
    public static int y(long pos) { return (int)(pos << 52 >> 52); }
    public static int z(long pos) { return (int)(pos << 26 >> 38); }
}
