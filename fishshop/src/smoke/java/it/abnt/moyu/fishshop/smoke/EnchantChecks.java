package it.abnt.moyu.fishshop.smoke;

import com.fancyinnovations.fancydialogs.api.FancyDialogs;
import it.abnt.moyu.fishshop.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;
import java.nio.file.*;
import java.util.*;

final class EnchantChecks {
    private final FishShop shop;
    private final Player player;
    private int checks;
    private final Path config;
    private EnchantChecks(FishShop shop, Player player) {
        this.shop = shop; this.player = player; config = shop.getDataFolder().toPath().resolve("enchants.yml");
    }
    static int run(FishShop shop, Player player) throws Exception { return new EnchantChecks(shop, player).run(); }
    private void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++; shop.getLogger().info("FORGE_CHECK_OK: " + label);
    }
    private void cmd(String command) { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "fishshop " + command.replace("PLAYER", player.getName())); }
    private ItemStack hand() { return player.getInventory().getItemInMainHand(); }
    private EnchantRules.State state() { return EnchantItems.state(hand()); }
    private int lapis() { return Arrays.stream(player.getInventory().getContents()).filter(Objects::nonNull).filter(i -> i.getType() == Material.LAPIS_LAZULI).mapToInt(ItemStack::getAmount).sum(); }
    private void chance(double value) throws Exception {
        var yaml = YamlConfiguration.loadConfiguration(config.toFile());
        for (String level : yaml.getConfigurationSection("levels").getKeys(false)) yaml.set("levels." + level + ".chance", value);
        yaml.set("repair.chance", value); yaml.save(config.toFile()); shop.enchanting().catalog().reload(); shop.enchanting().invalidate();
    }
    private void fresh() {
        player.getInventory().clear(); player.getInventory().setHeldItemSlot(0);
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND_PICKAXE));
        player.getInventory().setItem(1, new ItemStack(Material.LAPIS_LAZULI, 64));
        cmd("test set PLAYER 100");
    }
    static String token(Player player) {
        return FancyDialogs.get().getDialogRegistry().get(EnchantDialogs.id(player)).getData().buttons().stream()
                .flatMap(button -> button.actions().stream()).filter(action -> action.name().equals("moyu_forge") && action.data().startsWith("confirm "))
                .findFirst().orElseThrow().data().substring(8);
    }
    private void attempt(String id) { cmd((id.equals("repair") ? "forge PLAYER" : "enchant PLAYER " + id)); cmd("confirm PLAYER " + token(player)); }
    private int run() throws Exception {
        String originalConfig = Files.readString(config);
        try {
            var settings = shop.enchanting().catalog().settings();
            check(settings.offers().size() == 21 && settings.repairSuccesses() == 3, "21 configured enchantments and three repair successes");
            for (String invalid : List.of(originalConfig.replace("chance: 0.90", "chance: 1.1"),
                    originalConfig.replace("max-level: 5", "max-level: 99"), originalConfig.replace("LAPIS_LAZULI: 1", "LAPIS_LAZULI: -1"))) {
                Files.writeString(config, invalid);
                boolean rejected = false;
                try { shop.enchanting().catalog().reload(); } catch (IllegalArgumentException expected) { rejected = true; }
                check(rejected && shop.enchanting().catalog().settings() == settings, "invalid config preserves active enchant settings");
            }
            Files.writeString(config, originalConfig); chance(1); fresh();
            Bukkit.dispatchCommand(player, "fishshop enchant " + player.getName() + " efficiency");
            check(shop.balance(player) == 10000 && hand().getEnchantments().isEmpty(), "OP player cannot execute upgrade transaction");
            cmd("fumo PLAYER");
            var menu = FancyDialogs.get().getDialogRegistry().get(EnchantDialogs.id(player)).getData();
            check(menu.buttons().stream().anyMatch(b -> b.label().contains("效率")) && menu.buttons().stream().noneMatch(b -> b.label().contains("保护")), "main hand offers filter incompatible enchantments");
            var meta = hand().getItemMeta(); meta.displayName(Component.text("Keep forge name")); meta.lore(List.of(Component.text("Keep lore")));
            meta.getPersistentDataContainer().set(new NamespacedKey("qa", "keep"), PersistentDataType.STRING, "yes");
            hand().setItemMeta(meta);
            cmd("enchant PLAYER efficiency"); String once = token(player);
            check(shop.balance(player) == 10000 && lapis() == 64, "quote does not charge or mutate equipment");
            cmd("confirm PLAYER " + once);
            check(shop.balance(player) == 9990 && lapis() == 63 && hand().getEnchantmentLevel(Enchantment.EFFICIENCY) == 1, "successful attempt atomically pays materials and fish");
            check(hand().getItemMeta().displayName().equals(meta.displayName()) && hand().getItemMeta().lore().contains(Component.text("Keep lore"))
                    && "yes".equals(hand().getItemMeta().getPersistentDataContainer().get(new NamespacedKey("qa", "keep"), PersistentDataType.STRING)), "upgrade preserves foreign metadata");
            cmd("confirm PLAYER " + once); check(shop.balance(player) == 9990 && lapis() == 63, "replayed confirmation cannot charge twice");
            cmd("enchant PLAYER efficiency"); String swapped = token(player);
            player.getInventory().setItemInMainHand(new ItemStack(Material.IRON_PICKAXE)); cmd("confirm PLAYER " + swapped);
            check(shop.balance(player) == 9990 && hand().getEnchantments().isEmpty(), "swapped hand invalidates quoted purchase");
            fresh(); cmd("enchant PLAYER efficiency"); String moved = token(player); player.getInventory().setHeldItemSlot(2);
            player.getInventory().setItemInMainHand(new ItemStack(Material.DIAMOND_PICKAXE)); cmd("confirm PLAYER " + moved);
            check(shop.balance(player) == 10000, "identical equipment in another slot invalidates quote");
            fresh(); cmd("enchant PLAYER efficiency"); String stale = token(player); shop.enchanting().catalog().reload(); cmd("confirm PLAYER " + stale);
            check(shop.balance(player) == 10000, "configuration revision invalidates quote");
            fresh(); player.getInventory().setItem(1, null); attempt("efficiency");
            check(shop.balance(player) == 10000 && hand().getEnchantments().isEmpty(), "missing material leaves fish and equipment unchanged");
            fresh(); cmd("test set PLAYER 0"); attempt("efficiency");
            check(lapis() == 64 && hand().getEnchantments().isEmpty(), "insufficient fish never consumes material");
            fresh(); var named = player.getInventory().getItem(1); named.editMeta(m -> m.displayName(Component.text("Do not consume")));
            attempt("efficiency"); check(lapis() == 64 && shop.balance(player) == 10000, "custom materials cannot be accidentally consumed");
            fresh(); player.getInventory().setItem(1, null); var ore = new ItemStack(Material.LAPIS_LAZULI, 4);
            ore.editMeta(m -> m.getPersistentDataContainer().set(new NamespacedKey("moyumine", "ore"), PersistentDataType.STRING, "lapis"));
            player.getInventory().setItemInOffHand(ore); attempt("efficiency");
            check(lapis() == 3 && shop.balance(player) == 9990, "activity-tagged offhand ore is usable material");
            fresh(); hand().addEnchantment(Enchantment.SILK_TOUCH, 1); cmd("enchant PLAYER fortune");
            check(shop.balance(player) == 10000 && hand().getEnchantmentLevel(Enchantment.FORTUNE) == 0, "conflicting enchantment rejected");
            fresh(); hand().addEnchantment(Enchantment.EFFICIENCY, 5); cmd("enchant PLAYER efficiency");
            check(shop.balance(player) == 10000 && hand().getEnchantmentLevel(Enchantment.EFFICIENCY) == 5, "max level cannot be exceeded");
            fresh(); hand().editMeta(m -> m.getPersistentDataContainer().set(new NamespacedKey("moyumine", "kit"), PersistentDataType.BYTE, (byte) 1));
            cmd("enchant PLAYER efficiency"); check(shop.balance(player) == 10000 && hand().getEnchantments().isEmpty(), "starter equipment rejected");
            fresh(); hand().addEnchantment(Enchantment.EFFICIENCY, 3); chance(0);
            attempt("efficiency"); check(hand().getEnchantmentLevel(Enchantment.EFFICIENCY) == 2 && state().failures() == 1 && shop.balance(player) == 9920 && lapis() == 60, "failed 3 to 4 attempt downgrades and charges target-level cost");
            attempt("efficiency"); check(hand().getEnchantmentLevel(Enchantment.EFFICIENCY) == 2 && state().failures() == 2, "failed 2 to 3 attempt does not downgrade");
            chance(1); attempt("unbreaking"); check(state().failures() == 2 && hand().getEnchantmentLevel(Enchantment.UNBREAKING) == 1, "success on different enchant preserves shared failures");
            chance(0); for (int i = 0; i < 3; i++) attempt("efficiency");
            check(state().broken() && state().failures() == 5 && hand().getEnchantmentLevel(Enchantment.UNBREAKING) == 1, "fifth failure breaks item and preserves other enchantments");
            var before = ItemStack.serializeItemsAsBytes(player.getInventory().getContents()); long balance = shop.balance(player);
            cmd("enchant PLAYER efficiency"); check(Arrays.equals(before, ItemStack.serializeItemsAsBytes(player.getInventory().getContents())) && shop.balance(player) == balance, "broken equipment cannot upgrade");
            attempt("repair"); check(state().broken() && state().repairs() == 0 && shop.balance(player) == balance - 20, "failed repair costs once without progress loss");
            chance(1); attempt("repair"); attempt("repair"); check(state().broken() && state().repairs() == 2, "two successful repairs are not enough");
            var restored = ItemStack.deserializeBytes(hand().serializeAsBytes()); player.getInventory().setItemInMainHand(restored);
            check(state().repairs() == 2 && state().broken(), "serialized equipment retains repair state");
            chance(0); attempt("repair"); check(state().repairs() == 2, "failed repair retains prior successful progress");
            chance(1); attempt("repair"); check(!state().broken() && state().failures() == 0 && state().repairs() == 0
                    && hand().getEnchantmentLevel(Enchantment.EFFICIENCY) == 2, "third success restores without changing enchantments");
            chance(0); player.getInventory().setItem(1, new ItemStack(Material.LAPIS_LAZULI, 64));
            for (int i = 0; i < 5; i++) attempt("efficiency"); check(state().broken(), "equipment can break again after repair");
            var damaged = (Damageable) hand().getItemMeta(); damaged.setDamage(100); hand().setItemMeta(damaged); cmd("repair PLAYER hand");
            check(((Damageable) hand().getItemMeta()).getDamage() == 0 && state().broken(), "ordinary durability repair does not bypass broken state");
            chance(1); balance = shop.balance(player); for (int i = 0; i < 3; i++) attempt("repair");
            check(!state().broken() && shop.balance(player) == balance - 60, "second repair cycle has identical cost and success count");
            check(hand().getItemMeta().lore().stream().filter(line -> line.toString().contains("附魔工坊")).count() == 1, "status lore does not accumulate across attempts");
            fresh(); for (int slot = 2; slot < 36; slot++) player.getInventory().setItem(slot, new ItemStack(Material.STONE, 64));
            attempt("efficiency"); check(shop.balance(player) == 9990 && hand().getEnchantmentLevel(Enchantment.EFFICIENCY) == 1, "full inventory can upgrade in place");
        } finally {
            Files.writeString(config, originalConfig); shop.enchanting().catalog().reload(); shop.enchanting().invalidate(); fresh();
        }
        return checks;
    }
}
