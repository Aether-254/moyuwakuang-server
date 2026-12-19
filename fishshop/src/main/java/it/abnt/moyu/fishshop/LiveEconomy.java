package it.abnt.moyu.fishshop;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Registered by MoyuMine. FishShop never opens the activity database itself. */
public interface LiveEconomy {
    long balance(Player player);
    long trade(Player player, Catalog.Entry entry, int amount, boolean sell, ItemStack[] after);
}
