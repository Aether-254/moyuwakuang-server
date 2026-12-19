package it.abnt.moyu.game;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** Persistent-data tags that mark our own items. */
public final class Keys {
    /** On ore items: the ore key from config. Only tagged items can be sold. */
    public static NamespacedKey ORE;
    /** On starter-kit items: they vanish on death and cannot be dropped. */
    public static NamespacedKey KIT;
    /** On ground-coin item entities: the ground_coins row id. */
    public static NamespacedKey COIN;

    private Keys() {}

    public static void init(Plugin plugin) {
        ORE = new NamespacedKey(plugin, "ore");
        KIT = new NamespacedKey(plugin, "kit");
        COIN = new NamespacedKey(plugin, "coin");
    }

    public static String ore(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(ORE, PersistentDataType.STRING);
    }

    public static boolean kit(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(KIT, PersistentDataType.BYTE);
    }

    public static ItemStack tagKit(ItemStack item) {
        item.editMeta(m -> m.getPersistentDataContainer().set(KIT, PersistentDataType.BYTE, (byte) 1));
        return item;
    }
}
