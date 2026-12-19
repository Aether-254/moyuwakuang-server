package it.abnt.moyu.zones;

// Keep identical to zones-mod/src/main/java/it/abnt/moyu/zones/ZoneType.java (shared file format).

/**
 * What a block is in the event map. Stored as one byte per block; 0 (ENV) is the default and is
 * never written. The ids are part of the file format shared with the server plugin: never renumber.
 */
public enum ZoneType {
    /** Unmarked. Cannot be broken or built on. */
    ENV(0, "env", "环境", 0x00000000),
    /** Breakable and buildable; restored to its marked state on every refresh (e.g. tunnel air). */
    BREAKABLE_AND_RESET(1, "breakable_and_reset", "可破坏·重置", 0x5533B5E5),
    /** Breakable and buildable; never restored. */
    BREAKABLE(2, "breakable", "可破坏", 0x55E5C533),
    /** Regenerated as deepslate + deep ores on every refresh. */
    ORES_DEEP(3, "ores_deep", "矿区·深层", 0x669B4DE8),
    /** Regenerated as stone + shallow ores on every refresh. */
    ORES_SHALLOW(4, "ores_shallow", "矿区·浅层", 0x6633D17A);

    public final byte id;
    public final String key;
    public final String label;
    /** ARGB overlay colour. */
    public final int color;

    ZoneType(int id, String key, String label, int color) {
        this.id = (byte) id;
        this.key = key;
        this.label = label;
        this.color = color;
    }

    public static ZoneType byId(int id) {
        for (ZoneType t : values()) if (t.id == id) return t;
        return ENV;
    }
}
