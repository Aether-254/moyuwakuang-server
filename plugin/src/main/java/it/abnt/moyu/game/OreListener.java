package it.abnt.moyu.game;

import it.abnt.moyu.GameConfig;
import it.abnt.moyu.db.RegenStore;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Ore blocks drop exactly one tagged item (so lapis/redstone/copper multi-drops do not break
 * the price table), turn into stone, and grow back after a random delay.
 */
public final class OreListener implements Listener {
    private final Plugin plugin;
    private final Game game;
    private final RegenStore regen;
    private it.abnt.moyu.zones.ZoneMap zones;

    public void useZones(it.abnt.moyu.zones.ZoneMap zones) {
        this.zones = zones;
    }

    public OreListener(Plugin plugin, Game game, RegenStore regen) {
        this.plugin = plugin;
        this.game = game;
        this.regen = regen;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        GameConfig.Ore ore = game.cfg().oreByBlock.get(b.getType());
        if (ore == null) return;
        e.setExpToDrop(0);
        // With zones on, the whole-zone refresh rebuilds ore areas; no per-block regrowth.
        if (zones != null && zones.enabled()) return;
        Material original = b.getType();
        Material filler = filler(original);
        int min = ore.regenMin(), max = Math.max(ore.regenMin(), ore.regenMax());
        long due = Game.now() + ThreadLocalRandom.current().nextLong(min, max + 1L) * 1000L;
        regen.put(new RegenStore.Entry(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), original.name()), due);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (b.getType().isAir()) b.setType(filler, false);
        });
    }

    /** Replaces whatever vanilla dropped with one tagged item. No drop (wrong pickaxe) stays no drop. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent e) {
        GameConfig.Ore ore = game.cfg().oreByBlock.get(e.getBlockState().getType());
        if (ore == null) return;
        List<Item> items = e.getItems();
        if (items.isEmpty()) return;
        Item first = items.getFirst();
        items.subList(1, items.size()).clear();
        first.setItemStack(oreItem(ore));
    }

    public static ItemStack oreItem(GameConfig.Ore ore) {
        ItemStack stack = new ItemStack(ore.item(), 1);
        stack.editMeta(m -> m.getPersistentDataContainer().set(Keys.ORE, PersistentDataType.STRING, ore.key()));
        return stack;
    }

    private static Material filler(Material ore) {
        String n = ore.name();
        if (n.startsWith("DEEPSLATE_")) return Material.DEEPSLATE;
        if (n.startsWith("NETHER_") || ore == Material.ANCIENT_DEBRIS) return Material.NETHERRACK;
        return Material.STONE;
    }

    /** Runs every few seconds. A block a player is standing in waits a little longer. */
    public void regenTick() {
        long now = Game.now();
        for (RegenStore.Entry en : regen.due(now, 200)) {
            if (zones != null && zones.enabled()) {
                // Left over from before zones were turned on; restoring it could overwrite marked terrain.
                regen.delete(en);
                continue;
            }
            World w = Bukkit.getWorld(en.world());
            Material m = Material.matchMaterial(en.material());
            if (w == null || m == null) {
                regen.delete(en);
                continue;
            }
            Block b = w.getBlockAt(en.x(), en.y(), en.z());
            BoundingBox box = BoundingBox.of(b);
            boolean occupied = !w.getNearbyEntities(box, ent -> ent instanceof org.bukkit.entity.LivingEntity).isEmpty();
            if (occupied) {
                regen.put(en, now + 10_000L);
                continue;
            }
            b.setType(m, false);
            regen.delete(en);
        }
    }
}
