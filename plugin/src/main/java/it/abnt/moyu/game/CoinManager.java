package it.abnt.moyu.game;

import it.abnt.moyu.Money;
import it.abnt.moyu.db.Ledger;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Dropped 🐟 on the ground. The database row is the truth; the item entity is only a picture
 * of it. Entities are non-persistent and get re-created whenever their chunk loads, and a pickup
 * only pays if deleting the row succeeds, so a coin can never be paid twice or lost.
 */
public final class CoinManager implements Listener {
    private final Game game;
    private final Ledger ledger;
    private final Map<Long, UUID> live = new HashMap<>();

    public CoinManager(Game game, Ledger ledger) {
        this.game = game;
        this.ledger = ledger;
    }

    public void spawnAllLoaded() {
        for (Ledger.Coin c : ledger.allCoins()) {
            World w = Bukkit.getWorld(c.world());
            if (w != null && w.isChunkLoaded(((int) Math.floor(c.x())) >> 4, ((int) Math.floor(c.z())) >> 4)) spawn(c);
        }
    }

    public void spawn(Ledger.Coin c) {
        World w = Bukkit.getWorld(c.world());
        if (w == null) return;
        UUID existing = live.get(c.id());
        if (existing != null) {
            Entity e = Bukkit.getEntity(existing);
            if (e != null && e.isValid()) return;
        }
        ItemStack stack = new ItemStack(Material.GOLD_NUGGET);
        stack.editMeta(m -> {
            m.displayName(Game.mm("<gold>" + Money.format(c.cents()) + " 🐟</gold>"));
            m.getPersistentDataContainer().set(Keys.COIN, PersistentDataType.LONG, c.id());
        });
        Location at = new Location(w, c.x(), c.y(), c.z());
        Item item = w.dropItem(at, stack, i -> {
            i.setVelocity(new Vector());
            i.setGravity(false);
            i.setInvulnerable(true);
            i.setUnlimitedLifetime(true);
            i.setPersistent(false);
            i.setCanMobPickup(false);
            i.setPickupDelay(10);
            i.customName(Game.mm("<gold>" + Money.format(c.cents()) + " 🐟</gold>"));
            i.setCustomNameVisible(true);
        });
        live.put(c.id(), item.getUniqueId());
    }

    /** Moves a coin's row and re-creates its entity at the new spot. */
    public void relocate(Ledger.Coin c, Location to) {
        if (!ledger.moveCoin(c.id(), to.getX(), to.getY(), to.getZ())) return;
        UUID old = live.remove(c.id());
        if (old != null) {
            Entity e = Bukkit.getEntity(old);
            if (e != null) e.remove();
        }
        if (to.isChunkLoaded()) {
            spawn(new Ledger.Coin(c.id(), c.cents(), c.world(), to.getX(), to.getY(), to.getZ()));
        }
    }

    public void removeAll() {
        for (UUID id : live.values()) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        live.clear();
    }

    private static Long coinId(Item item) {
        return item.getItemStack().hasItemMeta()
                ? item.getItemStack().getItemMeta().getPersistentDataContainer().get(Keys.COIN, PersistentDataType.LONG)
                : null;
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        Chunk ch = e.getChunk();
        for (Entity en : ch.getEntities()) {
            if (en instanceof Item it && coinId(it) != null && !ledger.coinExists(coinId(it))) it.remove();
        }
        for (Ledger.Coin c : ledger.coinsInChunk(ch.getWorld().getName(), ch.getX(), ch.getZ())) spawn(c);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPickup(EntityPickupItemEvent e) {
        Long id = coinId(e.getItem());
        if (id == null) return;
        e.setCancelled(true);
        if (!(e.getEntity() instanceof Player p)) return;
        Session s = game.activeSession(p);
        if (s == null) return;
        long cents = ledger.pickupCoin(id, s.ldId);
        e.getItem().remove();
        live.remove(id);
        if (cents > 0) {
            p.sendMessage(Game.mm("<gold>捡到 " + Money.format(cents) + " 🐟</gold>"));
            p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
        }
    }

    @EventHandler
    public void onHopper(InventoryPickupItemEvent e) {
        if (coinId(e.getItem()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onMerge(ItemMergeEvent e) {
        if (coinId(e.getEntity()) != null || coinId(e.getTarget()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onDespawn(ItemDespawnEvent e) {
        if (coinId(e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Item it && coinId(it) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onBurn(EntityCombustEvent e) {
        if (e.getEntity() instanceof Item it && coinId(it) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onPortal(EntityPortalEvent e) {
        if (e.getEntity() instanceof Item it && coinId(it) != null) e.setCancelled(true);
    }
}
