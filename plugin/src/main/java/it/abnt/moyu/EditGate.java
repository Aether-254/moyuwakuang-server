package it.abnt.moyu;

import it.abnt.moyu.db.AuthStore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * mode: edit — the map-editing server behind the same proxy and login page. Nothing of the game
 * runs; this only lets the listed LINUX DO accounts in. Everyone arrives frozen and without OP,
 * proves who they are with a /login code from moyu.abnt.it, and then gets OP + creative. Anyone
 * else is kicked. OP is revoked on quit, so offline-mode names can never carry it.
 */
public final class EditGate implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Plugin plugin;
    private final GameConfig cfg;
    private final AuthStore auth;
    private final Map<UUID, String> editors = new HashMap<>();
    private final Map<UUID, Deque<Long>> attempts = new HashMap<>();

    public EditGate(Plugin plugin, GameConfig cfg, AuthStore auth) {
        this.plugin = plugin;
        this.cfg = cfg;
        this.auth = auth;
    }

    private boolean verified(Player p) {
        return editors.containsKey(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (p.isOp()) p.setOp(false);
        p.setGameMode(GameMode.ADVENTURE);
        p.sendMessage(MM.deserialize("<gold>摸鱼挖矿 · 地图编辑服</gold>"));
        p.sendMessage(MM.deserialize("<gray>只对编辑者开放。去 <aqua>" + cfg.publicUrl + "</aqua> 用 LINUX DO 登录拿码，然后 <yellow>/login 码</yellow></gray>"));
        // Kick anyone who does not prove themselves within two minutes.
        UUID id = p.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player pl = Bukkit.getPlayer(id);
            if (pl != null && !verified(pl)) pl.kick(Component.text("没有在 2 分钟内完成登录"));
        }, 20L * 120);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        attempts.remove(e.getPlayer().getUniqueId());
        if (editors.remove(e.getPlayer().getUniqueId()) != null) e.getPlayer().setOp(false);
    }

    public void login(Player p, String code) {
        if (verified(p)) {
            p.sendMessage(MM.deserialize("<yellow>你已经登录了</yellow>"));
            return;
        }
        long now = System.currentTimeMillis();
        Deque<Long> q = attempts.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>());
        while (!q.isEmpty() && now - q.peekFirst() > 60_000) q.pollFirst();
        q.addLast(now);
        if (q.size() > 5) {
            p.kick(Component.text("登录码试太多次了，稍后再来"));
            return;
        }
        Optional<AuthStore.Identity> who = auth.consumeCode(code);
        if (who.isEmpty()) {
            p.sendMessage(MM.deserialize("<red>登录码不对或者过期了，去网页上重新拿一个</red>"));
            return;
        }
        if (!cfg.isAdmin(who.get().ldId(), who.get().username())) {
            plugin.getLogger().warning("Edit server refused " + p.getName() + " as LINUX DO " + who.get().username() + " (" + who.get().ldId() + ")");
            p.kick(Component.text("编辑服只对编辑者开放"));
            return;
        }
        if (editors.containsValue(who.get().ldId())) {
            p.sendMessage(MM.deserialize("<red>这个 LINUX DO 账号已经在线了</red>"));
            return;
        }
        editors.put(p.getUniqueId(), who.get().ldId());
        attempts.remove(p.getUniqueId());
        p.setOp(true);
        p.setGameMode(GameMode.CREATIVE);
        plugin.getLogger().warning("Editor login: " + p.getName() + " as LINUX DO " + who.get().username() + " (" + who.get().ldId() + ")");
        p.sendMessage(MM.deserialize("<green>编辑者登录：" + MM.escapeTags(who.get().username()) + "。已给 OP 和创造模式，下线自动撤销</green>"));
    }

    public void revokeAll() {
        for (UUID id : editors.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.setOp(false);
        }
        editors.clear();
    }

    // ---- until verified, nothing works -----------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (verified(e.getPlayer())) return;
        String m = e.getMessage().toLowerCase(java.util.Locale.ROOT);
        if (!m.startsWith("/login ") && !m.equals("/login")) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(MM.deserialize("<red>先 /login</red>"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!verified(e.getPlayer()) && e.getFrom().distanceSquared(e.getTo()) > 0) {
            e.setTo(e.getFrom().setDirection(e.getTo().getDirection()));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (!verified(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!verified(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!verified(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (!verified(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && !verified(p)) e.setCancelled(true);
    }
}
