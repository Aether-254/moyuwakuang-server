package it.abnt.moyu.fishshop;

import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.Damageable;
import java.util.function.Predicate;

public final class InventoryTrade {
    private InventoryTrade() {}
    public static ItemStack[] plan(ItemStack[] original, int storageSize, Catalog.Entry entry, int amount,
                                   boolean sell, Predicate<ItemStack> eligible) {
        var next = new ItemStack[original.length];
        for (int i = 0; i < original.length; i++) next[i] = original[i] == null ? null : original[i].clone();
        int left = amount;
        if (sell) {
            // Sale uses storage and offhand, never the armor slots.
            for (int i = 0; i < next.length && left > 0; i++) {
                if (i >= storageSize && i != 40) continue;
                var item = next[i];
                if (item == null || item.getType() != entry.material() || !eligible.test(item)) continue;
                int take = Math.min(left, item.getAmount());
                left -= take;
                if (take == item.getAmount()) next[i] = null;
                else item.setAmount(item.getAmount() - take);
            }
            if (left != 0) throw new IllegalArgumentException("可出售物品不足，需要 " + amount + " 个 " + entry.key());
        } else {
            var incoming = createItem(entry);
            for (int i = 0; i < storageSize && left > 0; i++) {
                var item = next[i];
                if (item == null || !item.isSimilar(incoming)) continue;
                int take = Math.min(left, Math.max(0, item.getMaxStackSize() - item.getAmount()));
                item.setAmount(item.getAmount() + take); left -= take;
            }
            for (int i = 0; i < storageSize && left > 0; i++) {
                if (next[i] != null && !next[i].getType().isAir()) continue;
                int take = Math.min(left, incoming.getMaxStackSize());
                next[i] = incoming.clone(); next[i].setAmount(take); left -= take;
            }
            if (left != 0) throw new IllegalArgumentException("背包空间不足，本次交易未扣款");
        }
        return next;
    }

    public static ItemStack createItem(Catalog.Entry entry) {
        var item=new ItemStack(entry.material());
        var meta=item.getItemMeta();
        if(entry.potion()!=null)((PotionMeta)meta).setBasePotionType(entry.potion());
        if(entry.flight()!=null) {
            var firework=(FireworkMeta)meta;
            firework.setPower(entry.flight());firework.clearEffects();
        }
        item.setItemMeta(meta);
        return item;
    }

    public static ItemStack[] repair(ItemStack[] original,int slot) {
        if(slot<0||slot>=original.length)throw new IllegalArgumentException("无效修理栏位");
        ItemStack item=original[slot];
        if(item==null||item.getType().isAir()||item.getAmount()!=1||item.getType().getMaxDurability()<=0)
            throw new IllegalArgumentException("请将一件需要修理的装备拿在主手");
        if(!(item.getItemMeta() instanceof Damageable meta)||meta.isUnbreakable()||meta.getDamage()<=0)
            throw new IllegalArgumentException("主手装备不需要修理，未扣款");
        var next=new ItemStack[original.length];
        for(int i=0;i<original.length;i++)next[i]=original[i]==null?null:original[i].clone();
        meta.setDamage(0);next[slot].setItemMeta(meta);
        return next;
    }
}
