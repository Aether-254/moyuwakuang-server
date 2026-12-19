package it.abnt.moyu.fishshop;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class Enchanting {
    private record Quote(String token, long expires, int slot, ItemStack item, String offer,
                         EnchantCatalog.Settings settings, EnchantCatalog.Cost cost) {}
    private final FishShop shop;
    private final EnchantCatalog catalog;
    private final Map<UUID, Quote> quotes = new HashMap<>();
    private EnchantDialogs dialogs;
    public Enchanting(FishShop shop, EnchantCatalog catalog) { this.shop = shop; this.catalog = catalog; }
    public void enableDialogs() { dialogs = new EnchantDialogs(shop, this); }
    public EnchantCatalog catalog() { return catalog; }
    public void clear(Player player) {
        quotes.remove(player.getUniqueId());
        if (dialogs != null) dialogs.close(player);
    }
    public void invalidate() { for (var player : Bukkit.getOnlinePlayers()) clear(player); }
    private void ready(Player player) throws Exception {
        if (!player.isOnline() || player.isDead()) throw new IllegalArgumentException("玩家当前不能使用附魔工坊");
        if (dialogs == null) throw new IllegalArgumentException("FancyDialogs 未启用");
        shop.prepare(player);
        EnchantItems.requireEquipment(player.getInventory().getItemInMainHand());
    }
    public void menu(Player player) throws Exception {
        ready(player);
        quotes.remove(player.getUniqueId());
        dialogs.menu(player, player.getInventory().getItemInMainHand(), catalog.settings(), shop.balance(player));
    }
    public void quote(Player player, String id) throws Exception {
        ready(player);
        var rules = catalog.settings();
        var item = player.getInventory().getItemInMainHand();
        EnchantCatalog.Offer offer = null;
        EnchantCatalog.Cost cost;
        if (id.equals("repair")) {
            if (!EnchantItems.state(item).broken()) throw new IllegalArgumentException("装备没有破损，不需要打造");
            cost = rules.repair();
        } else {
            offer = rules.offers().get(id);
            if (offer == null) throw new IllegalArgumentException("未配置此附魔");
            EnchantItems.requireUpgrade(item, offer, rules);
            cost = rules.levels().get(item.getEnchantmentLevel(offer.enchantment()) + 1);
        }
        var quote = new Quote(UUID.randomUUID().toString(), System.currentTimeMillis() + 90_000,
                player.getInventory().getHeldItemSlot(), item.clone(), id, rules, cost);
        quotes.put(player.getUniqueId(), quote);
        dialogs.confirm(player, item, offer, rules, cost, quote.token(), shop.balance(player));
    }
    public void confirm(Player player, String token) throws Exception {
        ready(player);
        var quote = quotes.get(player.getUniqueId());
        if (quote == null || !quote.token().equals(token)) throw new IllegalArgumentException("确认已失效，请重新打开附魔工坊");
        // Consume before rolling or committing: retries cannot purchase twice or reroll a paid attempt.
        quotes.remove(player.getUniqueId());
        var inventory = player.getInventory();
        if (System.currentTimeMillis() > quote.expires() || quote.settings() != catalog.settings()
                || inventory.getHeldItemSlot() != quote.slot() || !inventory.getItemInMainHand().equals(quote.item()))
            throw new IllegalArgumentException("装备或配置已变化，请重新确认；未扣款");
        var item = quote.item();
        var rules = quote.settings();
        var offer = rules.offers().get(quote.offer());
        boolean repair = quote.offer().equals("repair");
        if (!repair) EnchantItems.requireUpgrade(item, offer, rules);
        var original = inventory.getContents();
        var after = EnchantItems.payMaterials(original, inventory.getStorageContents().length, quote.slot(), quote.cost());
        if (shop.balance(player) < quote.cost().fish()) throw new IllegalArgumentException("鱼币余额不足，材料和装备未变");
        int oldLevel = repair ? 0 : item.getEnchantmentLevel(offer.enchantment());
        var state = EnchantItems.state(item);
        double roll = ThreadLocalRandom.current().nextDouble();
        var outcome = repair ? EnchantRules.repair(oldLevel, state, rules.repairSuccesses(), quote.cost().chance(), roll)
                : EnchantRules.upgrade(oldLevel, offer.maximum(), state, rules.downgradeFrom(), rules.breakAfter(),
                        rules.consecutive(), quote.cost().chance(), roll);
        after[quote.slot()] = EnchantItems.apply(item, offer, outcome, rules);
        var service = new Catalog.Entry("forge_" + quote.offer(), item.getType(), quote.cost().fish(), 0, "forge");
        long balance = shop.commit(player, service, 1, false, quote.cost().fish(), original, after);
        String result;
        if (repair) result = !outcome.state().broken() ? "打造完成，破损已修复，失败计数归零"
                : (outcome.success() ? "打造成功" : "打造失败，进度保留") + "，进度 " + outcome.state().repairs() + "/" + rules.repairSuccesses();
        else result = (outcome.success() ? "附魔成功" : "附魔失败") + "，" + offer.label() + " " + oldLevel + " → " + outcome.level()
                + "；失败 " + outcome.state().failures() + "/" + rules.breakAfter()
                + (outcome.state().broken() ? "；装备破损，请打造修复" : "");
        player.sendMessage("[附魔工坊] " + result + "；消耗 " + EnchantDialogs.cost(quote.cost()) + "；余额 " + FishMoney.format(balance) + " 🐟");
        shop.getLogger().info("Forge player=" + player.getName() + " service=" + quote.offer() + " result=" + result
                + " cost=" + quote.cost().fish() + " balance=" + balance);
        try { dialogs.result(player, result, quote.offer(), outcome.state(), balance); }
        catch (Exception error) { shop.getLogger().log(java.util.logging.Level.WARNING, "Forge committed; result dialog failed", error); }
    }
}
