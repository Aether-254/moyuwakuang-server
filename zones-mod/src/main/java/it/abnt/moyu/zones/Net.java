package it.abnt.moyu.zones;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Wire format between the mod's client and the (integrated or dedicated) server. */
public final class Net {
    private Net() {}

    public static final int KIND_BOX = 1;        // ints: x0 y0 z0 x1 y1 z1
    public static final int KIND_POSITIONS = 2;  // longs: BlockPos.asLong
    public static final int KIND_COLUMNS = 3;    // ints: yMin yMax; longs: x<<32 | z
    public static final int KIND_FILL_AIR = 4;   // ints: x y z yMin yMax limit
    public static final int KIND_UNDO = 5;
    public static final int KIND_REDO = 6;
    public static final int KIND_RESYNC = 7;
    public static final int KIND_AIR_BOUNDS = 8; // ints: seed XYZ, minimum XYZ, maximum XYZ
    public static final int KIND_CANCEL = 9;
    public static final int KIND_SELECTION = 10; // longs: repeated section key + 64 bitmap words

    /** A new client gets one receipt per logical edit, even when positions need multiple packets. */
    public record Request(int id, int part, boolean last, Edit edit) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MoyuZones.ID, "request_v5"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (b, p) -> { b.writeVarInt(p.id); b.writeVarInt(p.part); b.writeBoolean(p.last); Edit.CODEC.encode(b, p.edit); },
                b -> new Request(b.readVarInt(), b.readVarInt(), b.readBoolean(), Edit.CODEC.decode(b)));
        @Override public Type<Request> type() { return TYPE; }
    }

    public record LegacyRequest(Request request) implements CustomPacketPayload {
        public static final Type<LegacyRequest> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MoyuZones.ID, "request_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, LegacyRequest> CODEC = Request.CODEC.map(LegacyRequest::new, LegacyRequest::request);
        @Override public Type<LegacyRequest> type() { return TYPE; }
    }

    public record V3Request(Request request) implements CustomPacketPayload {
        public static final Type<V3Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MoyuZones.ID, "request_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, V3Request> CODEC = Request.CODEC.map(V3Request::new, V3Request::request);
        @Override public Type<V3Request> type() { return TYPE; }
    }

    public record V4Request(Request request) implements CustomPacketPayload {
        public static final Type<V4Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MoyuZones.ID, "request_v4"));
        public static final StreamCodec<RegistryFriendlyByteBuf, V4Request> CODEC = Request.CODEC.map(V4Request::new, V4Request::request);
        @Override public Type<V4Request> type() { return TYPE; }
    }

    public record Receipt(int id, boolean accepted, int changed, String message) implements CustomPacketPayload {
        public static final Type<Receipt> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MoyuZones.ID, "receipt_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Receipt> CODEC = StreamCodec.of(
                (b, p) -> { b.writeVarInt(p.id); b.writeBoolean(p.accepted); b.writeVarInt(p.changed); b.writeUtf(p.message, 512); },
                b -> new Receipt(b.readVarInt(), b.readBoolean(), b.readVarInt(), b.readUtf(512)));
        @Override public Type<Receipt> type() { return TYPE; }
    }

    /** Client → server: one edit. zoneType encodes the destination and optional source filter. */
    public record Edit(int kind, byte zoneType, boolean include, int[] ints, long[] longs) implements CustomPacketPayload {
        public static final Type<Edit> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MoyuZones.ID, "edit"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Edit> CODEC = StreamCodec.of(
                (buf, e) -> {
                    buf.writeVarInt(e.kind);
                    buf.writeByte(e.zoneType);
                    buf.writeBoolean(e.include);
                    buf.writeVarIntArray(e.ints);
                    buf.writeLongArray(e.longs);
                },
                buf -> new Edit(buf.readVarInt(), buf.readByte(), buf.readBoolean(), buf.readVarIntArray(4096), readLongs(buf)));

        @Override
        public Type<Edit> type() {
            return TYPE;
        }
    }

    private static long[] readLongs(RegistryFriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > 4096) throw new IllegalArgumentException("too many positions: " + n);
        long[] out = new long[n];
        for (int i = 0; i < n; i++) out[i] = buf.readLong();
        return out;
    }

    /** Server → client: replaces these sections. {@code reset} clears everything first (join). Empty data = removed. */
    public record Sync(boolean reset, String dim, long[] keys, byte[][] data) implements CustomPacketPayload {
        public Sync {
            if (keys.length != data.length || keys.length > SECTIONS_PER_SYNC) throw new IllegalArgumentException("Invalid section count");
            keys = keys.clone();
            byte[][] snapshot = new byte[data.length][];
            for (int i = 0; i < data.length; i++) {
                if (data[i].length != 0 && data[i].length != 4096) throw new IllegalArgumentException("Invalid section size");
                snapshot[i] = data[i].clone();
            }
            data = snapshot;
        }
        public static final Type<Sync> TYPE = new Type<>(Identifier.fromNamespaceAndPath(MoyuZones.ID, "sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = StreamCodec.of(
                (buf, s) -> {
                    buf.writeBoolean(s.reset);
                    buf.writeUtf(s.dim);
                    buf.writeVarInt(s.keys.length);
                    for (int i = 0; i < s.keys.length; i++) {
                        buf.writeLong(s.keys[i]);
                        buf.writeByteArray(s.data[i]);
                    }
                },
                buf -> {
                    boolean reset = buf.readBoolean();
                    String dim = buf.readUtf();
                    int n = buf.readVarInt();
                    if (n < 0 || n > SECTIONS_PER_SYNC) throw new IllegalArgumentException("Invalid section count");
                    long[] keys = new long[n];
                    byte[][] data = new byte[n][];
                    for (int i = 0; i < n; i++) {
                        keys[i] = buf.readLong();
                        data[i] = buf.readByteArray(4096);
                    }
                    return new Sync(reset, dim, keys, data);
                });

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }

    /** Sections per sync packet: 128 * 4 KiB = 512 KiB, under the large-payload limit below. */
    public static final int SECTIONS_PER_SYNC = 128;

    public static void register() {
        PayloadTypeRegistry.playC2S().register(Edit.TYPE, Edit.CODEC);
        PayloadTypeRegistry.playC2S().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.playC2S().register(LegacyRequest.TYPE, LegacyRequest.CODEC);
        PayloadTypeRegistry.playC2S().register(V3Request.TYPE, V3Request.CODEC);
        PayloadTypeRegistry.playC2S().register(V4Request.TYPE, V4Request.CODEC);
        PayloadTypeRegistry.playS2C().register(Receipt.TYPE, Receipt.CODEC);
        PayloadTypeRegistry.playS2C().registerLarge(Sync.TYPE, Sync.CODEC, 1 << 20);
    }
}
