package it.abnt.moyu.game;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chat line "<Name> message": clicking the name opens that player's LINUX DO profile. Only names
 * proven by /login get a link; a player still in limbo has an unverified (offline-mode) name.
 */
public final class ChatLinks implements Listener {
    private final Game game;
    /** Snapshot for the async chat thread; refreshed from the main thread every second. */
    private final Map<UUID, String> verified = new ConcurrentHashMap<>();

    public ChatLinks(Game game) {
        this.game = game;
    }

    /** Main thread. */
    public void refresh(Iterable<? extends org.bukkit.entity.Player> online) {
        Map<UUID, String> now = new java.util.HashMap<>();
        for (var p : online) {
            String name = game.verifiedLdUsername(p.getUniqueId());
            if (name != null) now.put(p.getUniqueId(), name);
        }
        verified.keySet().retainAll(now.keySet());
        verified.putAll(now);
    }

    /** A fresh connection is unverified until /login, whatever name it uses. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
        verified.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        verified.remove(e.getPlayer().getUniqueId());
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        String ld = verified.get(e.getPlayer().getUniqueId());
        if (ld == null) return;
        String url = "https://linux.do/u/" + URLEncoder.encode(ld, StandardCharsets.UTF_8);
        e.renderer((source, displayName, message, viewer) -> Component.text("<")
                .append(displayName
                        .clickEvent(ClickEvent.openUrl(url))
                        .hoverEvent(HoverEvent.showText(Component.text("查看 LINUX DO 主页：" + ld, NamedTextColor.AQUA))))
                .append(Component.text("> "))
                .append(message));
    }
}
