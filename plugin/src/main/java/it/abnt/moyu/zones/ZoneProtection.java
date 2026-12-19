package it.abnt.moyu.zones;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;

/** env (everything unmarked) can be neither broken nor built on. OPs in creative are exempt for map work. */
public final class ZoneProtection implements Listener {
    private final ZoneMap zones;

    public ZoneProtection(ZoneMap zones) {
        this.zones = zones;
    }

    private static boolean staff(Player p) {
        return p.isOp() && p.getGameMode() == GameMode.CREATIVE;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!zones.enabled() || staff(e.getPlayer())) return;
        if (zones.type(e.getBlock()) == ZoneType.ENV) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(net.kyori.adventure.text.Component.text("这里挖不动"));
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!zones.enabled() || staff(e.getPlayer())) return;
        if (zones.type(e.getBlock()) == ZoneType.ENV) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(net.kyori.adventure.text.Component.text("这里不能放方块"));
        }
    }
}
