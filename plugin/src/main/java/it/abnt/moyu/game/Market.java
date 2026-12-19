package it.abnt.moyu.game;

import it.abnt.moyu.GameConfig;
import it.abnt.moyu.Money;
import it.abnt.moyu.db.Ledger;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.ArrayList;
import java.util.List;

/** Selling ore and buying upgrades. Both only work inside the sell zone. */
public final class Market {
    private final Game game;

    public Market(Game game) {
        this.game = game;
    }

    private boolean check(Player p, Session s) {
        if (s == null) {
            p.sendMessage(Game.mm("<red>先 /login</red>"));
            return false;
        }
        if (!game.inSellZone(p.getLocation())) {
            p.sendMessage(Game.mm("<red>要在出售区里才能买卖</red>"));
            return false;
        }
        if (game.ledger().marketClosed()) {
            p.sendMessage(Game.mm("<red>奖池已经发完，市场关闭了，现在只能 /cashout 收手</red>"));
            return false;
        }
        return true;
    }

    /** Value of the sellable ore in the inventory, at list price (the pool may cover less). */
    public long inventoryValue(Player p) {
        long total = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            GameConfig.Ore ore = ore(it);
            if (ore != null) total += ore.price() * it.getAmount();
        }
        return total;
    }

    public void sellAll(Player p) {
        Session s = game.activeSession(p);
        if (!check(p, s)) return;
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        List<Long> prices = new ArrayList<>();
        List<Integer> slots = new ArrayList<>();
        for (int slot = 0; slot < contents.length; slot++) {
            GameConfig.Ore ore = ore(contents[slot]);
            if (ore == null) continue;
            for (int i = 0; i < contents[slot].getAmount(); i++) {
                prices.add(ore.price());
                slots.add(slot);
            }
        }
        if (prices.isEmpty()) {
            p.sendMessage(Game.mm("<gray>背包里没有能卖的矿</gray>"));
            return;
        }
        long[] arr = prices.stream().mapToLong(Long::longValue).toArray();
        Ledger.SaleResult r = game.ledger().sell(s.ldId, arr, game.cfg().minOrePrice, sale -> {
            removeSold(contents, slots, sale.sold());
            return game.snapshot(p, s, contents);
        });
        inv.setContents(contents);
        int soldCount = 0;
        for (boolean sold : r.sold()) if (sold) soldCount++;
        if (soldCount > 0) {
            p.sendMessage(Game.mm("<green>卖了 " + soldCount + " 个，+" + Money.format(r.cents()) + " 🐟，余额 "
                    + Money.format(game.ledger().balance(s.ldId)) + " 🐟</green>"));
        }
        if (soldCount < arr.length) {
            p.sendMessage(Game.mm("<yellow>奖池不够了，还有 " + (arr.length - soldCount) + " 个没卖出去</yellow>"));
        }
        if (r.marketClosedNow()) {
            p.getServer().broadcast(Game.mm("<gold>奖池发完了！市场关闭，大家现在只能收手</gold>"));
        }
    }

    private static void removeSold(ItemStack[] contents, List<Integer> slots, boolean[] sold) {
        int[] soldPerSlot = new int[contents.length];
        for (int i = 0; i < sold.length; i++) {
            if (sold[i]) {
                soldPerSlot[slots.get(i)]++;
            }
        }
        for (int slot = 0; slot < contents.length; slot++) {
            if (soldPerSlot[slot] == 0) continue;
            ItemStack it = contents[slot].clone();
            int left = it.getAmount() - soldPerSlot[slot];
            if (left <= 0) contents[slot] = null;
            else {
                it.setAmount(left);
                contents[slot] = it;
            }
        }
    }

    public void buy(Player p, GameConfig.ShopItem item) {
        Session s = game.activeSession(p);
        if (!check(p, s)) return;
        ItemStack[] contents = p.getInventory().getContents();
        for (GameConfig.ItemSpec spec : item.items()) {
            if (!add(contents, p.getInventory().getStorageContents().length, spec.stack())) {
                p.sendMessage(Game.mm("<red>背包空间不够，腾出位置再买</red>"));
                return;
            }
        }
        Ledger.PurchaseResult result = game.ledger().buy(s.ldId, item.price(), item.key(), item.limit(), game.snapshot(p, s, contents));
        if (result == Ledger.PurchaseResult.LIMIT_REACHED) {
            p.sendMessage(Game.mm("<red>" + item.name() + " 每局最多买 " + item.limit() + " 个</red>"));
            return;
        }
        if (result == Ledger.PurchaseResult.INSUFFICIENT) {
            p.sendMessage(Game.mm("<red>余额不够，" + item.name() + " 要 " + Money.format(item.price()) + " 🐟</red>"));
            return;
        }
        p.getInventory().setContents(contents);
        p.sendMessage(Game.mm("<green>买了 " + item.name() + "，余额 " + Money.format(game.ledger().balance(s.ldId)) + " 🐟</green>"));
    }

    private GameConfig.Ore ore(ItemStack it) {
        String key = Keys.ore(it);
        return key == null ? null : game.cfg().oreByKey.get(key);
    }

    private static boolean add(ItemStack[] contents, int storageSize, ItemStack incoming) {
        int left = incoming.getAmount();
        for (int i = 0; i < storageSize && left > 0; i++) {
            ItemStack slot = contents[i];
            if (slot == null || !slot.isSimilar(incoming)) continue;
            int n = Math.min(left, Math.max(0, slot.getMaxStackSize() - slot.getAmount()));
            contents[i] = slot.clone();
            contents[i].setAmount(slot.getAmount() + n);
            left -= n;
        }
        for (int i = 0; i < storageSize && left > 0; i++) {
            if (contents[i] != null && !contents[i].getType().isAir()) continue;
            int n = Math.min(left, incoming.getMaxStackSize());
            contents[i] = incoming.clone();
            contents[i].setAmount(n);
            left -= n;
        }
        return left == 0;
    }
}
