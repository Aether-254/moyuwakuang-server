package it.abnt.moyu.fishshop;

import com.fancyinnovations.fancydialogs.api.FancyDialogs;
import com.fancyinnovations.fancydialogs.api.data.DialogData;
import com.google.gson.Gson;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import java.util.*;
import java.util.stream.Collectors;

/** Per-player dialogs contain one-use confirmations, never client-supplied prices or target players. */
public final class EnchantDialogs {
    private final FishShop shop;
    private final Enchanting service;
    private final Gson json = new Gson();
    public EnchantDialogs(FishShop shop, Enchanting service) {
        this.shop = shop; this.service = service;
        FancyDialogs.get().getDialogActionRegistry().registerAction("moyu_forge", (player, dialog, data) -> {
            if (!shop.isEnabled()) return;
            Bukkit.getScheduler().runTask(shop, () -> {
                if (!player.isOnline()) return;
                try {
                    var args = data.split(" ");
                    switch (args[0]) {
                        case "menu" -> service.menu(player);
                        case "quote" -> { if (args.length == 2) service.quote(player, args[1]); }
                        case "confirm" -> { if (args.length == 2) service.confirm(player, args[1]); }
                        case "cancel" -> service.clear(player);
                        default -> throw new IllegalArgumentException("无效工坊操作");
                    }
                } catch (IllegalArgumentException error) { player.sendMessage("[附魔工坊] " + error.getMessage()); }
                catch (Exception error) {
                    player.sendMessage("[附魔工坊] 操作未完成，请联系管理员检查交易记录");
                    shop.getLogger().log(java.util.logging.Level.SEVERE, "Forge action failed", error);
                }
            });
        });
    }
    public static String id(Player player) { return "moyu_fumo_" + player.getUniqueId().toString().replace("-", ""); }
    public void close(Player player) {
        var registry = FancyDialogs.get().getDialogRegistry();
        var previous = registry.get(id(player));
        if (previous != null) { previous.close(player); registry.unregister(previous.getId()); }
    }
    private static Map<String, Object> button(String label, String action) {
        return Map.of("label", label, "width", 185, "actions", List.of(Map.of("name", "moyu_forge", "data", action)));
    }
    private void show(Player player, String title, String body, List<Map<String, Object>> buttons) {
        close(player);
        var data = Map.of("id", id(player), "title", title, "canCloseWithEscape", true,
                "body", List.of(Map.of("text", body, "width", 350)), "buttons", buttons, "columns", 2,
                "exitAction", button("关闭", "cancel"));
        var api = FancyDialogs.get();
        var dialog = api.createDialog(json.fromJson(json.toJson(data), DialogData.class));
        api.getDialogRegistry().register(dialog);
        dialog.open(player);
    }
    public void menu(Player player, ItemStack item, EnchantCatalog.Settings rules, long balance) {
        var state = EnchantItems.state(item);
        String body = "主手：<lang:" + item.getType().translationKey() + ">\n余额 " + FishMoney.format(balance) + " 🐟\n"
                + (rules.consecutive() ? "连续" : "累计") + "失败 " + state.failures() + "/" + rules.breakAfter()
                + "；当前等级达到 " + rules.downgradeFrom() + " 后，升级失败降 1 级。\n"
                + "失败也消耗材料和鱼币。每种附魔单独升 1 级，失败次数整件装备共用。";
        var buttons = new ArrayList<Map<String, Object>>();
        if (state.broken()) {
            body += "\n\n装备破损，暂停附魔。打造进度 " + state.repairs() + "/" + rules.repairSuccesses()
                    + "，失败不减进度；修复不改变已有附魔和耐久。";
            buttons.add(button("打造修复 · " + percent(rules.repair().chance()), "quote repair"));
        } else {
            for (var offer : rules.offers().values()) {
                int level = item.getEnchantmentLevel(offer.enchantment());
                if (!EnchantItems.compatible(item, offer) || level >= offer.maximum()) continue;
                buttons.add(button(offer.label() + " " + level + " → " + (level + 1), "quote " + offer.id()));
            }
            if (buttons.isEmpty()) body += "\n\n当前装备没有可升级的附魔（已满级、不适用或冲突）。";
        }
        show(player, "<light_purple>附魔工坊 · fumo</light_purple>", body, buttons);
    }
    public void confirm(Player player, ItemStack item, EnchantCatalog.Offer offer, EnchantCatalog.Settings rules,
                        EnchantCatalog.Cost cost, String token, long balance) {
        var state = EnchantItems.state(item);
        String description;
        if (offer == null) description = "破损打造 " + state.repairs() + "/" + rules.repairSuccesses()
                + "\n成功：进度 +1，达到 " + rules.repairSuccesses() + " 次后恢复附魔并清零失败次数。\n失败：保留进度。重复破损不加价、不降低概率。";
        else {
            int level = item.getEnchantmentLevel(offer.enchantment());
            description = offer.label() + " " + level + " → " + (level + 1)
                    + "\n失败：" + (level >= rules.downgradeFrom() ? "降至 " + (level - 1) + " 级" : "等级保持不变")
                    + "，失败计数 " + state.failures() + " → " + (state.failures() + 1)
                    + (state.failures() + 1 >= rules.breakAfter() ? "，本次失败将破损" : "") + "。";
        }
        String body = "主手：<lang:" + item.getType().translationKey() + ">\n" + description + "\n\n成功率 " + percent(cost.chance())
                + "\n每次消耗：" + cost(cost) + "\n余额 " + FishMoney.format(balance)
                + " 🐟\n成功或失败均扣材料和鱼币。确认有效期 90 秒，换装备后需重新确认。";
        show(player, offer == null ? "确认破损打造" : "确认本次附魔", body, List.of(button("确认消耗并尝试", "confirm " + token), button("返回选择", "menu")));
    }
    public void result(Player player, String result, String previous, EnchantRules.State state, long balance) {
        var buttons = new ArrayList<Map<String, Object>>();
        if (state.broken()) buttons.add(button("继续打造修复", "quote repair"));
        else if (!previous.equals("repair")) {
            var offer = service.catalog().settings().offers().get(previous);
            if (offer != null && player.getInventory().getItemInMainHand().getEnchantmentLevel(offer.enchantment()) < offer.maximum())
                buttons.add(button("再次尝试此附魔", "quote " + previous));
        }
        buttons.add(button("查看主手装备", "menu"));
        show(player, "本次打造结果", result + "\n余额 " + FishMoney.format(balance) + " 🐟", buttons);
    }
    public static String percent(double value) {
        return java.math.BigDecimal.valueOf(value).movePointRight(2).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
    }
    public static String cost(EnchantCatalog.Cost cost) {
        return cost.materials().entrySet().stream().map(entry -> (entry.getKey() == Material.LAPIS_LAZULI ? "青金石" : entry.getKey().name())
                + " ×" + entry.getValue()).collect(Collectors.joining(" + ")) + " + " + FishMoney.format(cost.fish()) + " 🐟";
    }
}
