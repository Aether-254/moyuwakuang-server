package it.abnt.moyu.fishshop.smoke;

import it.abnt.moyu.fishshop.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import com.fancyinnovations.fancydialogs.api.FancyDialogs;
import org.bukkit.plugin.java.JavaPlugin;
import java.nio.file.*;
import java.util.*;

public final class ShopSmoke extends JavaPlugin implements Listener {
    private FishShop shop;
    private int checks;
    private boolean started;
    @Override public void onEnable() {
        if (!getServer().getWorldContainer().toPath().toAbsolutePath().toString().contains("build-server-check"))
            throw new IllegalStateException("QA server only");
        shop = (FishShop) Bukkit.getPluginManager().getPlugin("MoyuFishShop");
        try{Files.deleteIfExists(getDataFolder().toPath().resolve("result.json"));}catch(Exception error){throw new RuntimeException(error);}
        Bukkit.getPluginManager().registerEvents(this, this);
    }
    @EventHandler public void join(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (started || !p.getName().equals("MoyuZoneQA")) return;
        started = true;
        Bukkit.getScheduler().runTaskLater(this, () -> run(p), 60);
    }
    private void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++; getLogger().info("SHOP_CHECK_OK: " + name);
    }
    private void cmd(String cmd) { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "fishshop " + cmd); }
    private int count(Player p, Material material) {
        return Arrays.stream(p.getInventory().getContents()).filter(Objects::nonNull).filter(i -> i.getType() == material).mapToInt(ItemStack::getAmount).sum();
    }
    private void run(Player p) {
        try {
            p.setOp(true); p.setGameMode(GameMode.CREATIVE); p.getInventory().clear();
            cmd("test reset MoyuZoneQA");
            cmd("test set MoyuZoneQA 10");
            check(shop.balance(p) == 1000, "test balance starts independently at 10.00");
            p.getInventory().addItem(new ItemStack(Material.COAL, 32));
            Bukkit.dispatchCommand(p, "fishshop sell MoyuZoneQA coal 16");
            check(shop.balance(p) == 1000 && count(p, Material.COAL) == 32, "OP cannot invoke sell as player");
            Bukkit.dispatchCommand(p, "fishshop shop MoyuZoneQA bread 1");
            check(shop.balance(p) == 1000 && count(p, Material.BREAD) == 0, "OP cannot invoke shop as player");
            cmd("sell MoyuZoneQA COAL 16");
            check(shop.balance(p) == 1016 && count(p, Material.COAL) == 16, "console sells exact quantity using material alias");
            cmd("sell MoyuZoneQA coal 17");
            check(shop.balance(p) == 1016 && count(p, Material.COAL) == 16, "insufficient ore leaves balance and inventory unchanged");
            cmd("shop MoyuZoneQA bread 8");
            check(shop.balance(p) == 1000 && count(p, Material.BREAD) == 8, "console purchases exact quantity");
            cmd("shop MoyuZoneQA diamond_pickaxe 6");
            check(shop.balance(p) == 1000 && count(p, Material.DIAMOND_PICKAXE) == 0, "insufficient funds never deliver items");
            var before = ItemStack.serializeItemsAsBytes(p.getInventory().getContents());
            for (String amount : new String[]{"0", "-1", "1.5", "NaN", "2147483647", "2305"}) cmd("shop MoyuZoneQA bread " + amount);
            check(shop.balance(p) == 1000 && Arrays.equals(before, ItemStack.serializeItemsAsBytes(p.getInventory().getContents())), "invalid amounts rejected atomically");
            for (int i = 0; i < 36; i++) p.getInventory().setItem(i, new ItemStack(Material.STONE, 64));
            cmd("shop MoyuZoneQA bread 1");
            check(shop.balance(p) == 1000 && count(p, Material.BREAD) == 0, "full inventory never charges");
            p.getInventory().clear();
            cmd("shop MoyuZoneQA totem 2");
            check(shop.balance(p) == 1000 && count(p, Material.TOTEM_OF_UNDYING) == 0, "bulk limit rejection is atomic");
            cmd("shop MoyuZoneQA totem 1");
            check(shop.balance(p) == 750 && count(p, Material.TOTEM_OF_UNDYING) == 1, "one limited item succeeds");
            cmd("shop MoyuZoneQA totem 1");
            check(shop.balance(p) == 750 && count(p, Material.TOTEM_OF_UNDYING) == 1, "persistent item limit blocks second purchase");
            Bukkit.dispatchCommand(p, "fishshop modify sell COAL 0.02");
            check(shop.catalog().find("sell", "coal").price() == 2, "OP price change applied immediately");
            shop.catalog().reload();
            check(shop.catalog().find("sell", "coal").price() == 2, "modified price persisted to YAML");
            p.setOp(false);
            Bukkit.dispatchCommand(p, "fishshop modify sell COAL 99");
            check(shop.catalog().find("sell", "coal").price() == 2, "non-OP cannot alter price");
            Bukkit.dispatchCommand(p, "fishshop test set MoyuZoneQA 999");
            check(shop.balance(p) == 750, "non-OP cannot grant test money");
            p.setOp(true);
            cmd("modify sell coal -1"); cmd("modify sell coal 0.001"); cmd("modify sell coal 0");
            check(shop.catalog().find("sell", "coal").price() == 2, "invalid prices preserve last good catalog");
            p.getInventory().clear(); p.getInventory().addItem(new ItemStack(Material.COAL, 16));
            cmd("sell MoyuZoneQA coal 16");
            check(shop.balance(p) == 782 && count(p, Material.COAL) == 0, "transaction uses new persisted price");
            cmd("modify sell coal 0.01");
            cmd("modify shop dirt 0.01");
            check(shop.catalog().find("shop", "DIRT").price() == 1, "new material can be configured in game");
            cmd("shop MoyuZoneQA DIRT 65");
            check(count(p, Material.DIRT) == 65 && shop.balance(p) == 717, "items split across stacks without loss");
            var plugin = Bukkit.getPluginManager().getPlugin("FancyDialogs");
            check(plugin != null && plugin.isEnabled(), "FancyDialogs 1.4.0 loaded on Paper 1.21.11");
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "dialog open moyu_fishshop MoyuZoneQA");
            Class<?> action = plugin.getClass().getClassLoader().loadClass("com.fancyinnovations.fancydialogs.actions.defaultActions.ConsoleCommandDialogAction");
            var execute = Arrays.stream(action.getMethods()).filter(m -> m.getName().equals("execute")).findFirst().orElseThrow();
            execute.invoke(action.getField("INSTANCE").get(null), p, null, "fishshop shop {player} bread 8");
            Bukkit.getScheduler().runTaskLater(this, () -> finish(p), 5);
        } catch (Throwable error) { fail(error); }
    }
    private void finish(Player p) {
        try {
            check(count(p, Material.BREAD) == 8 && shop.balance(p) == 701, "real FancyDialogs console action resolves player and commits trade");
            checks+=CatalogChecks.run(getDataFolder().toPath());
            cmd("test reset MoyuZoneQA");cmd("test set MoyuZoneQA 1000");
            for(var entry:shop.catalog().list("shop")) {
                p.getInventory().clear();long before=shop.balance(p);
                cmd("shop MoyuZoneQA "+entry.key()+" 1");
                check(shop.balance(p)==before-entry.price()&&count(p,entry.material())==1,"purchase exact product: "+entry.key());
                var delivered=Arrays.stream(p.getInventory().getContents()).filter(Objects::nonNull).findFirst().orElseThrow();
                check(delivered.getEnchantments().isEmpty(),"no enchantments: "+entry.key());
                if(entry.potion()!=null)check(((PotionMeta)delivered.getItemMeta()).getBasePotionType()==entry.potion(),"real potion effect: "+entry.key());
                if(entry.flight()!=null) {
                    var firework=delivered.getData(io.papermc.paper.datacomponent.DataComponentTypes.FIREWORKS);
                    getLogger().info("ROCKET_COMPONENT="+firework+" legacyMeta="+delivered.getItemMeta().getAsString());
                    check(firework!=null&&firework.flightDuration()==entry.flight()&&firework.effects().isEmpty(),"flight one rocket without explosions");
                }
            }
            repairChecks(p);
            sellAllChecks(p);
            checks+=EnchantChecks.run(shop,p);
            var registry=FancyDialogs.get().getDialogRegistry();
            for(String id:List.of("tadiao","restaurant","kuanggong","tiejiang","maoxianjia","gongjiang","feixing","gongjiang_repair","fumo","shoukuang")) {
                var dialog=registry.get(id);check(dialog!=null,"dialog registered: "+id);
                for(var button:dialog.getData().buttons())for(var action:button.actions()) {
                    if(action.name().equals("console_command")&&action.data().startsWith("fishshop shop ")) {
                        String[] args=action.data().split(" ");var entry=shop.catalog().find("shop",args[3]);
                        check(entry!=null&&button.label().contains(FishMoney.format(entry.price()*Integer.parseInt(args[4]))),"button price agrees with catalog: "+id+"/"+args[3]);
                    }
                    if(action.name().equals("console_command")&&action.data().startsWith("fishshop sellall ")) {
                        var entry=shop.catalog().find("sell",action.data().split(" ")[3]);
                        check(entry!=null&&button.label().contains(FishMoney.format(entry.price())),"buyback button follows catalog: "+entry.key());
                    }
                }
            }
            cmd("modify shop healing 0.25");
            check(registry.get("tadiao").getData().buttons().stream().anyMatch(b->b.label().contains("治疗")&&b.label().contains("0.25")),"price change refreshes live dialog");
            cmd("modify shop healing 0.20");
            FancyDialogs.get().getDialogActionRegistry().getAction("moyu_forge").execute(p,registry.get("fumo"),"quote efficiency");
            Bukkit.getScheduler().runTaskLater(this,()->confirmForgeAction(p),5);
        } catch (Throwable error) { fail(error); }
    }
    private void sellAllChecks(Player p) throws Exception {
        p.getInventory().clear();cmd("test set MoyuZoneQA 0");
        p.getInventory().setItem(0,new ItemStack(Material.COAL,23));p.getInventory().setItemInOffHand(new ItemStack(Material.COAL,7));
        var kit=new ItemStack(Material.COAL,4);kit.editMeta(m->m.getPersistentDataContainer().set(new NamespacedKey("moyumine","kit"),PersistentDataType.BYTE,(byte)1));
        p.getInventory().setItem(1,kit);
        Bukkit.dispatchCommand(p,"fishshop sellall MoyuZoneQA coal");
        check(shop.balance(p)==0&&count(p,Material.COAL)==34,"OP cannot execute sellall as player");
        cmd("sellall MoyuZoneQA coal");check(shop.balance(p)==30&&count(p,Material.COAL)==4,"sellall sells storage and offhand while keeping kit items");
        cmd("sellall MoyuZoneQA coal");check(shop.balance(p)==30&&count(p,Material.COAL)==4,"empty eligible buyback cannot credit twice");
        p.getInventory().clear();for(int slot=0;slot<36;slot++)p.getInventory().setItem(slot,new ItemStack(Material.COAL,64));
        p.getInventory().setItemInOffHand(new ItemStack(Material.COAL,64));cmd("sellall MoyuZoneQA coal");
        check(shop.balance(p)==2334&&count(p,Material.COAL)==64,"sellall respects configured per-trade maximum");
        cmd("sellall MoyuZoneQA coal");check(shop.balance(p)==2398&&count(p,Material.COAL)==0,"remaining ore can be sold on next click");
    }
    private void confirmForgeAction(Player p) {
        try {
            var dialog=FancyDialogs.get().getDialogRegistry().get(EnchantDialogs.id(p));
            check(dialog!=null,"real FancyDialogs forge action opens confirmation");
            String action="confirm "+EnchantChecks.token(p);
            var executor=FancyDialogs.get().getDialogActionRegistry().getAction("moyu_forge");
            executor.execute(p,dialog,action);executor.execute(p,dialog,action);
            Bukkit.getScheduler().runTaskLater(this,()->finishForgeAction(p),5);
        } catch(Throwable error){fail(error);}
    }
    private void finishForgeAction(Player p) {
        try {
            check(shop.balance(p)==9990&&count(p,Material.LAPIS_LAZULI)==63,"real FancyDialogs repeated confirm charges exactly once");
            var state=EnchantItems.state(p.getInventory().getItemInMainHand());
            check(p.getInventory().getItemInMainHand().getEnchantmentLevel(org.bukkit.enchantments.Enchantment.EFFICIENCY)==1||state.failures()==1,"dialog action commits one enchant outcome");
            // Leave a near-break level-three item for UI evidence at the default probabilities.
            var item=new ItemStack(Material.DIAMOND_PICKAXE);
            var offer=shop.enchanting().catalog().settings().offers().get("efficiency");
            item=EnchantItems.apply(item,offer,new EnchantRules.Outcome(3,new EnchantRules.State(4,false,0),true),shop.enchanting().catalog().settings());
            p.getInventory().setItemInMainHand(item);
            FancyDialogs.get().getDialogRegistry().get("fumo").open(p);
            getDataFolder().mkdirs();
            Files.writeString(getDataFolder().toPath().resolve("result.json"), "{\"passed\":true,\"checks\":" + checks + ",\"mode\":\"test\"}");
            getLogger().info("SHOP_SMOKE_PASS checks=" + checks);
        } catch (Throwable error) { fail(error); }
    }
    @Override public boolean onCommand(org.bukkit.command.CommandSender sender,org.bukkit.command.Command command,String label,String[] args) {
        if(!(sender instanceof Player p)||!p.getName().equals("MoyuZoneQA")||args.length!=1)return true;
        try {
            switch(args[0]) {
                case "menu" -> shop.enchanting().menu(p);
                case "quote" -> shop.enchanting().quote(p,"efficiency");
                case "broken" -> {
                    var item=p.getInventory().getItemInMainHand();
                    item=EnchantItems.apply(item,null,new EnchantRules.Outcome(0,new EnchantRules.State(5,true,2),false),shop.enchanting().catalog().settings());
                    p.getInventory().setItemInMainHand(item);shop.enchanting().quote(p,"repair");
                }
            }
        } catch(Exception error){fail(error);}
        return true;
    }
    private void repairChecks(Player p) throws Exception {
        p.getInventory().clear();p.getInventory().setHeldItemSlot(0);
        var pick=new ItemStack(Material.DIAMOND_PICKAXE);
        var meta=(Damageable)pick.getItemMeta();meta.setDamage(100);
        meta.displayName(net.kyori.adventure.text.Component.text("Keep this name"));
        meta.getPersistentDataContainer().set(new NamespacedKey(this,"marker"),PersistentDataType.STRING,"preserve");
        pick.setItemMeta(meta);p.getInventory().setItemInMainHand(pick);
        long balance=shop.balance(p);
        Bukkit.dispatchCommand(p,"fishshop repair MoyuZoneQA hand");
        check(shop.balance(p)==balance&&((Damageable)p.getInventory().getItemInMainHand().getItemMeta()).getDamage()==100,"OP player cannot bypass console repair");
        cmd("test set MoyuZoneQA 0");cmd("repair MoyuZoneQA hand");
        check(shop.balance(p)==0&&((Damageable)p.getInventory().getItemInMainHand().getItemMeta()).getDamage()==100,"insufficient funds leaves damaged item untouched");
        cmd("test set MoyuZoneQA 10");
        for(int i=1;i<36;i++)p.getInventory().setItem(i,new ItemStack(Material.STONE,64));
        cmd("repair MoyuZoneQA hand");
        var repaired=(Damageable)p.getInventory().getItemInMainHand().getItemMeta();
        check(shop.balance(p)==960&&repaired.getDamage()==0,"full inventory repair charges once and restores durability");
        check(repaired.displayName().equals(meta.displayName())&&"preserve".equals(repaired.getPersistentDataContainer().get(new NamespacedKey(this,"marker"),PersistentDataType.STRING)),"repair preserves name and persistent data");
        cmd("repair MoyuZoneQA hand");check(shop.balance(p)==960,"full durability does not charge");
        meta.setDamage(100);meta.getPersistentDataContainer().set(new NamespacedKey("moyumine","kit"),PersistentDataType.BYTE,(byte)1);
        pick.setItemMeta(meta);p.getInventory().setItemInMainHand(pick);cmd("repair MoyuZoneQA hand");
        check(shop.balance(p)==960&&((Damageable)p.getInventory().getItemInMainHand().getItemMeta()).getDamage()==100,"starter kit repair rejected");
        p.getInventory().clear();cmd("repair MoyuZoneQA hand");check(shop.balance(p)==960,"empty hand does not charge");
        var rod=new ItemStack(Material.FISHING_ROD);var damaged=(Damageable)rod.getItemMeta();damaged.setDamage(10);rod.setItemMeta(damaged);
        p.getInventory().setItemInMainHand(rod);cmd("repair MoyuZoneQA hand");check(shop.balance(p)==960,"unlisted item does not charge");
        p.getInventory().clear();
    }
    private void fail(Throwable error) {
        getLogger().log(java.util.logging.Level.SEVERE, "SHOP_SMOKE_FAIL", error);
        try { getDataFolder().mkdirs(); Files.writeString(getDataFolder().toPath().resolve("result.json"), "{\"passed\":false}"); }
        catch (Exception ignored) {}
    }
}
