package it.abnt.moyu.fishshop;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import java.util.*;

public final class EnchantItems {
    private static final NamespacedKey FAILURES = key("forge_failures"), BROKEN = key("forge_broken"),
            REPAIRS = key("forge_repairs"), LORE = key("forge_lore");
    private EnchantItems() {}
    private static NamespacedKey key(String name) { return new NamespacedKey("moyufishshop", name); }
    public static void requireEquipment(ItemStack item) {
        if (item == null || item.getAmount() != 1 || item.getType().getMaxDurability() <= 0)
            throw new IllegalArgumentException("请将一件装备拿在主手，护甲需要先脱下");
        if (item.getItemMeta().getPersistentDataContainer().has(new NamespacedKey("moyumine", "kit")))
            throw new IllegalArgumentException("初始装备不能附魔或打造");
    }
    public static EnchantRules.State state(ItemStack item) {
        var data = item.getItemMeta().getPersistentDataContainer();
        return new EnchantRules.State(data.getOrDefault(FAILURES, PersistentDataType.INTEGER, 0),
                data.getOrDefault(BROKEN, PersistentDataType.BYTE, (byte) 0) != 0,
                data.getOrDefault(REPAIRS, PersistentDataType.INTEGER, 0));
    }
    public static boolean compatible(ItemStack item, EnchantCatalog.Offer offer) {
        var enchantment = offer.enchantment();
        return enchantment.canEnchantItem(item) && item.getEnchantments().keySet().stream()
                .noneMatch(other -> !other.equals(enchantment) && (other.conflictsWith(enchantment) || enchantment.conflictsWith(other)));
    }
    public static void requireUpgrade(ItemStack item, EnchantCatalog.Offer offer, EnchantCatalog.Settings rules) {
        requireEquipment(item);
        if (state(item).broken()) throw new IllegalArgumentException("装备已破损，请先完成打造修复");
        if (!compatible(item, offer)) throw new IllegalArgumentException("此附魔不适用或与现有附魔冲突");
        if (item.getEnchantmentLevel(offer.enchantment()) >= offer.maximum()) throw new IllegalArgumentException("该附魔已达到配置的最高等级");
    }
    public static ItemStack apply(ItemStack original, EnchantCatalog.Offer offer, EnchantRules.Outcome outcome,
                                  EnchantCatalog.Settings rules) {
        var result = original.clone();
        var meta = result.getItemMeta();
        if (offer != null) {
            meta.removeEnchant(offer.enchantment());
            if (outcome.level() > 0 && !meta.addEnchant(offer.enchantment(), outcome.level(), false))
                throw new IllegalStateException("Failed to apply configured enchantment");
        }
        var state = outcome.state();
        var data = meta.getPersistentDataContainer();
        data.set(FAILURES, PersistentDataType.INTEGER, state.failures());
        data.set(BROKEN, PersistentDataType.BYTE, (byte) (state.broken() ? 1 : 0));
        data.set(REPAIRS, PersistentDataType.INTEGER, state.repairs());
        var lore = new ArrayList<>(Optional.ofNullable(meta.lore()).orElse(List.of()));
        String old = data.get(LORE, PersistentDataType.STRING);
        if (old != null) lore.remove(Component.text(old, NamedTextColor.GRAY));
        String status = state.broken() ? "[附魔工坊] 破损 | 打造 " + state.repairs() + "/" + rules.repairSuccesses()
                : "[附魔工坊] 失败 " + state.failures() + "/" + rules.breakAfter();
        lore.add(Component.text(status, NamedTextColor.GRAY));
        data.set(LORE, PersistentDataType.STRING, status);
        meta.lore(lore);
        result.setItemMeta(meta);
        return result;
    }
    public static ItemStack[] payMaterials(ItemStack[] original, int storageSize, int heldSlot, EnchantCatalog.Cost cost) {
        var after = Arrays.stream(original).map(item -> item == null ? null : item.clone()).toArray(ItemStack[]::new);
        for (var required : cost.materials().entrySet()) {
            int left = required.getValue();
            for (int slot = 0; slot < after.length && left > 0; slot++) {
                if (slot == heldSlot || (slot >= storageSize && slot != 40)) continue;
                var item = after[slot];
                if (item == null || item.getType() != required.getKey() || !plainMaterial(item)) continue;
                int take = Math.min(left, item.getAmount());
                left -= take;
                if (take == item.getAmount()) after[slot] = null;
                else item.setAmount(item.getAmount() - take);
            }
            if (left > 0) throw new IllegalArgumentException("材料不足: " + required.getKey() + " ×" + required.getValue() + "（不消耗自定义或初始物品）");
        }
        return after;
    }
    private static boolean plainMaterial(ItemStack item) {
        var copy = item.clone();
        var meta = copy.getItemMeta();
        // Activity ore provenance is valid; named/lore/custom-plugin items are not crafting currency.
        meta.getPersistentDataContainer().remove(new NamespacedKey("moyumine", "ore"));
        copy.setItemMeta(meta);
        return copy.isSimilar(new ItemStack(copy.getType()));
    }
}
