package it.abnt.moyu.game;

import it.abnt.moyu.db.Ledger;
import it.abnt.moyu.fishshop.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;

/** Loaded only when the optional FishShop plugin is present. */
public final class FishShopIntegration implements LiveEconomy {
    private final Game game;
    private final FishShop shop;
    private FishShopIntegration(Game game, FishShop shop) { this.game = game; this.shop = shop; }
    public static void register(Plugin plugin, Game game) {
        var shop = (FishShop) Bukkit.getPluginManager().getPlugin("MoyuFishShop");
        if (shop == null || !shop.isEnabled()) return;
        if (shop.testMode()) {
            plugin.getLogger().warning("FishShop is in TEST mode. Test trades are blocked while MoyuMine is enabled; set mode: live and restart.");
            return;
        }
        Bukkit.getServicesManager().register(LiveEconomy.class, new FishShopIntegration(game, shop), plugin, ServicePriority.Normal);
    }
    private Session session(Player player) {
        if (game.isStaff(player)) throw new IllegalArgumentException("管理员账号不开局、没有鱼币，不能交易。要测交易请用普通账号");
        Session s = game.activeSession(player);
        if (s == null) throw new IllegalArgumentException("需要先通过 Linux DO 登录并进入本局");
        return s;
    }
    @Override public long balance(Player player) { return game.ledger().balance(session(player).ldId); }
    @Override public long trade(Player player, Catalog.Entry entry, int amount, boolean sell, ItemStack[] after) {
        Session s = session(player);
        if (game.ledger().marketClosed() || game.ledger().ended()) throw new IllegalArgumentException("活动市场已关闭");
        long cents = Math.multiplyExact(entry.price(), amount);
        var body = game.snapshot(player, s, after);
        if (sell) {
            long min = Math.min(game.cfg().minOrePrice,
                    shop.catalog().list("sell").stream().mapToLong(Catalog.Entry::price).min().orElse(game.cfg().minOrePrice));
            if (!game.ledger().sellExact(s.ldId, cents, min, body)) throw new IllegalArgumentException("奖池不足以支付指定数量，本次未出售");
        } else {
            var result = game.ledger().buy(s.ldId, cents, entry.key(), entry.limit(), amount, body);
            if (result == Ledger.PurchaseResult.INSUFFICIENT) throw new IllegalArgumentException("本局鱼币余额不足");
            if (result == Ledger.PurchaseResult.LIMIT_REACHED) throw new IllegalArgumentException("超过本局该商品限购数量");
        }
        return game.ledger().balance(s.ldId);
    }
}
