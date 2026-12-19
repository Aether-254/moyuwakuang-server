package it.abnt.moyu.zones;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ZoneSyncIsolationTest {
    @Test void integratedServerMutationMustNotChangeClientWithoutAnInvalidation() {
        ZoneData server = new ZoneData();
        ZoneData client = new ZoneData();
        String dim = "minecraft:overworld";
        long key = ZoneData.key(0, 4, 0);
        server.set(dim, 1, 65, 1, ZoneType.ORES_SHALLOW.id);
        client.putSection(dim, key, server.section(dim, key));
        server.set(dim, 1, 65, 1, ZoneType.ORES_DEEP.id);
        assertEquals(ZoneType.ORES_SHALLOW, client.get(dim, 1, 65, 1),
                "The client must retain its acknowledged snapshot until the next sync invalidates its mesh");
        client.putSection(dim, key, server.section(dim, key));
        assertEquals(ZoneType.ORES_DEEP, client.get(dim, 1, 65, 1));
    }
}
