package it.abnt.moyu.game;

import it.abnt.moyu.GameConfig;
import it.abnt.moyu.Money;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Server-side chest menus. Browser-client compatibility still requires an actual client test. */
public final class Menus implements Listener {
    public static final class Holder implements InventoryHolder {
        final String kind;
        final Map<Integer, String> slots = new HashMap<>();
        Inventory inventory;

        Holder(String kind) {
            this.kind = kind;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final int SELL_SLOT = 13;

    private final Game game;
    private final Market market;

    public Menus(Game game, Market market) {
        this.game = game;
        this.market = market;
    }

    public void openShop(Player p) {
        if (!precheck(p)) return;
        Holder h = new Holder("shop");
        Inventory inv = Bukkit.createInventory(h, 54, Game.mm("<dark_green>商店</dark_green> <gray>余额 "
                + Money.format(game.ledger().balance(game.session(p).ldId)) + "🐟</gray>"));
        h.inventory = inv;
        int slot = 0;
        for (GameConfig.ShopItem item : game.cfg().shop.values()) {
            if (slot >= 54) break;
            ItemStack icon = item.items().getFirst().stack();
            List<Component> lore = new ArrayList<>();
            lore.add(Game.mm("<gold>" + Money.format(item.price()) + " 🐟</gold>"));
            if (item.limit() > 0) lore.add(Game.mm("<gray>每局限购 " + item.limit() + " 个</gray>"));
            lore.add(Game.mm("<gray>买的装备死了会掉</gray>"));
            icon.editMeta(m -> {
                m.displayName(Game.mm("<white>" + item.name() + "</white>"));
                m.lore(lore);
                m.addItemFlags(ItemFlag.values());
            });
            inv.setItem(slot, icon);
            h.slots.put(slot, item.key());
            slot++;
        }
        p.openInventory(inv);
    }

    public void openSell(Player p) {
        if (!precheck(p)) return;
        Holder h = new Holder("sell");
        Inventory inv = Bukkit.createInventory(h, 27, Game.mm("<dark_green>出售区</dark_green>"));
        h.inventory = inv;
        int count = game.countOres(p);
        long value = market.inventoryValue(p);
        ItemStack button = new ItemStack(count > 0 ? Material.EMERALD_BLOCK : Material.GRAY_STAINED_GLASS_PANE);
        button.editMeta(m -> {
            m.displayName(Game.mm(count > 0 ? "<green>全部卖出</green>" : "<gray>没有能卖的矿</gray>"));
            m.lore(List.of(
                    Game.mm("<white>" + count + " 个矿，按价目共 " + Money.format(value) + " 🐟</white>"),
                    Game.mm(game.cfg().unlimitedPool ? "<gray>卖出的钱直接进本局余额</gray>" : "<gray>奖池剩余 " + Money.format(game.ledger().pool()) + " 🐟</gray>")));
        });
        inv.setItem(SELL_SLOT, button);
        int slot = 18;
        for (GameConfig.Ore ore : game.cfg().oreByKey.values()) {
            if (slot >= 27) break;
            ItemStack icon = new ItemStack(ore.item());
            icon.editMeta(m -> {
                m.displayName(Game.mm("<white>" + ore.name() + "</white>"));
                m.lore(List.of(Game.mm("<gold>" + Money.format(ore.price()) + " 🐟 / 个</gold>")));
            });
            inv.setItem(slot++, icon);
        }
        p.openInventory(inv);
    }

    private boolean precheck(Player p) {
        if (game.session(p) == null) {
            p.sendMessage(Game.mm("<red>先 /login</red>"));
            return false;
        }
        if (!game.inSellZone(p.getLocation())) {
            p.sendMessage(Game.mm("<red>要在出售区里才能打开</red>"));
            return false;
        }
        return true;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        int slot = e.getRawSlot();
        if (h.kind.equals("shop")) {
            String key = h.slots.get(slot);
            GameConfig.ShopItem item = key == null ? null : game.cfg().shop.get(key);
            if (item != null) {
                market.buy(p, item);
                p.closeInventory();
                openShop(p);
            }
        } else if (h.kind.equals("sell") && slot == SELL_SLOT) {
            p.closeInventory();
            market.sellAll(p);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof Holder) e.setCancelled(true);
    }
}
