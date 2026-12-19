package it.abnt.moyu.game;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;
import com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent;
import it.abnt.moyu.Money;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;

import java.util.EnumSet;
import java.util.Set;

/** The rules of the mine: limbo, protection, PVP, death, and everything that is switched off. */
public final class GameListener implements Listener {
    private static final Set<EntityDamageEvent.DamageCause> BAD_DEATH_SPOTS = EnumSet.of(
            EntityDamageEvent.DamageCause.LAVA, EntityDamageEvent.DamageCause.FIRE,
            EntityDamageEvent.DamageCause.FIRE_TICK, EntityDamageEvent.DamageCause.VOID,
            EntityDamageEvent.DamageCause.HOT_FLOOR);

    private final Plugin plugin;
    private final Game game;

    public GameListener(Plugin plugin, Game game) {
        this.plugin = plugin;
        this.game = game;
    }

    private static boolean staff(Player p) {
        return p.isOp() && p.getGameMode() == GameMode.CREATIVE;
    }

    // ---- connection ----------------------------------------------------------------------

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        e.joinMessage(null);
        // Nobody arrives as OP: names are unverified in offline mode. Staff get OP back via /login.
        Game.revokeUnverifiedOp(e.getPlayer());
        if (game.ledger().ended() && !e.getPlayer().isOp()) {
            e.getPlayer().kick(Game.mm("<gold>活动已经结束了</gold>"));
            return;
        }
        if (!e.getPlayer().isOp()) game.enterLimbo(e.getPlayer());
        else game.refreshVisibility();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        e.quitMessage(null);
        game.quit(e.getPlayer());
    }

    /** Limbo players cannot walk around. */
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        if (p.isOp() || game.session(p) != null) return;
        if (e.getFrom().distanceSquared(e.getTo()) > 0) e.setTo(e.getFrom().setDirection(e.getTo().getDirection()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (!e.getPlayer().isOp() && game.session(e.getPlayer()) == null) e.setCancelled(true);
    }

    /** Brigadier rejects non-ASCII command names, so /收手 is caught here before parsing. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        String msg = e.getMessage().trim();
        if (msg.equals("/收手") || msg.startsWith("/收手 ")) {
            e.setCancelled(true);
            boolean confirm = msg.endsWith("确认") || msg.endsWith("confirm");
            game.startCashout(e.getPlayer(), confirm);
        }
    }

    // ---- damage, PVP, protection ---------------------------------------------------------

    private static Player attacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        Session vs = game.session(victim);
        if (vs == null) {
            if (!victim.isOp()) e.setCancelled(true);
            return;
        }
        if (vs.protectedAt(Game.now())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Player atk = attacker(e.getDamager());
        if (atk == null) return;
        Session as = game.session(atk);
        if (as == null) {
            if (!atk.isOp()) e.setCancelled(true);
            return;
        }
        if (e.getEntity() instanceof Player victim && victim != atk) {
            if (game.inSafeZone(victim.getLocation()) || game.inSafeZone(atk.getLocation())) {
                e.setCancelled(true);
                atk.sendActionBar(Game.mm("<yellow>安全区内不能 PVP</yellow>"));
                return;
            }
        }
        // Attacking anything ends your own protection.
        game.endProtection(atk, as);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHitMonitor(EntityDamageByEntityEvent e) {
        Player atk = attacker(e.getDamager());
        if (atk == null || !(e.getEntity() instanceof Player victim) || victim == atk) return;
        Session as = game.session(atk), vs = game.session(victim);
        if (as != null) game.tag(as);
        if (vs != null) game.tag(vs);
    }

    /** Any damage that lands interrupts a cash-out in progress. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamageMonitor(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && e.getFinalDamage() > 0) {
            Session s = game.session(p);
            if (s != null) game.cancelCashout(s, "受伤了，收手被打断");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBoost(PlayerElytraBoostEvent e) {
        Session s = game.session(e.getPlayer());
        if (s != null && s.taggedAt(Game.now())) {
            e.setCancelled(true);
            e.setShouldConsume(false);
            e.getPlayer().sendActionBar(Game.mm("<red>战斗中不能放烟花加速</red>"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(PlayerLaunchProjectileEvent e) {
        if (!(e.getProjectile() instanceof EnderPearl)) return;
        Session s = game.session(e.getPlayer());
        if (s != null && s.taggedAt(Game.now())) {
            e.setCancelled(true);
            e.setShouldConsume(false);
            e.getPlayer().sendActionBar(Game.mm("<red>战斗中不能扔末影珍珠</red>"));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPortal(PlayerTeleportEvent e) {
        if (e.getCause() != PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) return;
        Session s = game.session(e.getPlayer());
        if (s != null) game.protect(s, game.cfg().portalProtectSeconds, false);
    }

    @EventHandler
    public void onPortalCreate(PortalCreateEvent e) {
        // Only the prebuilt portals. Server-made exit portals (NETHER_PAIR) are left alone.
        if (e.getReason() == PortalCreateEvent.CreateReason.FIRE) e.setCancelled(true);
    }

    // ---- death & respawn -----------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        Session s = game.session(p);
        if (s == null) return;
        e.getDrops().removeIf(Keys::kit);
        e.setDroppedExp(0);
        e.setKeepInventory(false);
        EntityDamageEvent last = p.getLastDamageCause();
        boolean bad = (last != null && BAD_DEATH_SPOTS.contains(last.getCause()))
                || p.getLocation().getBlock().getType() == Material.LAVA
                || p.getLocation().getY() < p.getWorld().getMinHeight();
        long dropped = game.dropOnDeath(p, s, bad);
        if (dropped > 0) {
            p.sendMessage(Game.mm("<red>你死了，掉了 " + Money.format(dropped) + " 🐟 在地上，谁捡算谁的</red>"));
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Session s = game.session(e.getPlayer());
        if (s == null) return;
        e.setRespawnLocation(game.cfg().spawn);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (game.session(e.getPlayer()) == s) game.respawned(e.getPlayer(), s);
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (!e.getPlayer().isOp() && game.session(e.getPlayer()) == null) {
            e.setCancelled(true);
            return;
        }
        if (Keys.kit(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(Game.mm("<gray>开局装备不能丢</gray>"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && !p.isOp() && game.session(p) == null) e.setCancelled(true);
    }

    // ---- world rules ---------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (staff(e.getPlayer())) return;
        if (game.session(e.getPlayer()) == null || game.inSafeZone(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (staff(e.getPlayer())) return;
        if (game.session(e.getPlayer()) == null || game.inSafeZone(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (!staff(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucket(PlayerBucketFillEvent e) {
        if (!staff(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent e) {
        e.getInventory().setResult(null);
    }

    /** No chests, furnaces, anvils, ender chests or tables. Our own menus are allowed. */
    @EventHandler(ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (e.getInventory().getHolder(false) instanceof Menus.Holder) return;
        if (e.getPlayer() instanceof Player p && staff(p)) return;
        InventoryType t = e.getInventory().getType();
        if (t != InventoryType.PLAYER && t != InventoryType.CRAFTING) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (!(e.getEntity() instanceof Mob mob)) return;
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM && game.inSafeZone(e.getLocation())) {
            e.setCancelled(true);
            return;
        }
        // Hard-mode mobs wear armor; they must never drop it, or the shop is pointless.
        mob.setCanPickupItems(false);
        EntityEquipment eq = mob.getEquipment();
        if (eq != null) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                try {
                    eq.setDropChance(slot, 0f);
                } catch (IllegalArgumentException ignored) {
                    // slot not valid for this mob
                }
            }
        }
    }
}
