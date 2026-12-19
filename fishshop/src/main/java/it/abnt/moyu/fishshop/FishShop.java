package it.abnt.moyu.fishshop;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;
import java.util.logging.Level;

public final class FishShop extends JavaPlugin implements Listener {
    private Catalog catalog;
    private TestLedger test;
    private boolean testMode;
    private int maxAmount;
    private MerchantDialogs dialogs;
    private Enchanting enchanting;
    public Catalog catalog() { return catalog; }
    public Enchanting enchanting() { return enchanting; }
    public boolean testMode() { return testMode; }
    public int maxAmount() { return maxAmount; }
    private String prefix() { return testMode ? "[测试鱼币] " : "[活动鱼币] "; }
    @Override public void onEnable() {
        try {
            saveDefaultConfig();
            String mode = getConfig().getString("mode", "test");
            if (!Set.of("test", "live").contains(mode)) throw new IllegalArgumentException("mode must be test or live");
            testMode = mode.equals("test");
            maxAmount = getConfig().getInt("max-amount", 2304);
            if (maxAmount < 1 || maxAmount > 2304) throw new IllegalArgumentException("max-amount must be 1..2304");
            if (!getDataFolder().toPath().resolve("prices.yml").toFile().exists()) saveResource("prices.yml", false);
            catalog = new Catalog(getDataFolder().toPath().resolve("prices.yml"));
            if(!getDataFolder().toPath().resolve("merchants.yml").toFile().exists())saveResource("merchants.yml",false);
            if(!getDataFolder().toPath().resolve("enchants.yml").toFile().exists())saveResource("enchants.yml",false);
            enchanting = new Enchanting(this, new EnchantCatalog(getDataFolder().toPath().resolve("enchants.yml")));
            if (testMode) test = new TestLedger(getDataFolder().toPath().resolve("test-balances.db"));
            if(Bukkit.getPluginManager().isPluginEnabled("FancyDialogs")) {
                enchanting.enableDialogs();
                dialogs=new MerchantDialogs(this);dialogs.refresh();
            }
            Bukkit.getPluginManager().registerEvents(this, this);
            getLogger().info("Mode=" + mode + "; sell=" + catalog.list("sell").size() + "; shop=" + catalog.list("shop").size());
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Cannot start FishShop", e);
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }
    @Override public void onDisable() {
        if (enchanting != null) enchanting.invalidate();
        if (test != null) try { test.close(); } catch (Exception e) { getLogger().log(Level.WARNING, "Close test ledger", e); }
    }
    private void testOnly() {
        if (!testMode) throw new IllegalArgumentException("当前为正式模式，禁止测试余额操作");
        if (Bukkit.getPluginManager().isPluginEnabled("MoyuMine")) throw new IllegalArgumentException("已加载活动插件，测试交易被停用；请重启切换 live 模式");
    }
    private LiveEconomy live() {
        var provider = Bukkit.getServicesManager().load(LiveEconomy.class);
        if (provider == null) throw new IllegalArgumentException("活动账本尚未启用，交易未执行");
        return provider;
    }
    public long balance(Player player) throws Exception {
        if (testMode) { testOnly(); return test.balance(player.getUniqueId().toString()); }
        return live().balance(player);
    }
    private static boolean console(CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender;
    }
    private static void permission(CommandSender sender, String name) {
        if (!sender.hasPermission(name)) throw new IllegalArgumentException("没有权限: " + name);
    }
    private static Player player(String name) {
        if (!name.matches("[A-Za-z0-9_]{1,16}")) throw new IllegalArgumentException("需要完整玩家名，不支持选择器");
        Player p = Bukkit.getPlayerExact(name);
        if (p == null) throw new IllegalArgumentException("玩家不在线: " + name);
        return p;
    }
    private int amount(String text) {
        if (!text.matches("[1-9][0-9]{0,3}")) throw new IllegalArgumentException("数量必须是正整数");
        int n = Integer.parseInt(text);
        if (n > maxAmount) throw new IllegalArgumentException("单次最多 " + maxAmount + " 个");
        return n;
    }
    private void trade(CommandSender sender, String[] args) throws Exception {
        if (!console(sender)) throw new IllegalArgumentException("sell / shop 仅允许服务器控制台执行，OP 也不能在聊天框直接执行");
        if (args.length != 4) throw new IllegalArgumentException("用法: fishshop sell|shop PLAYER ITEM AMOUNT");
        Player p = player(args[1]);
        if (p.isDead()) throw new IllegalArgumentException("玩家死亡中，不能交易");
        boolean sell = args[0].equals("sell");
        var entry = catalog.find(args[0], args[2]);
        if (entry == null) throw new IllegalArgumentException("商品未配置: " + args[2]);
        int amount = amount(args[3]);
        long total = Math.multiplyExact(entry.price(), amount);
        if (testMode) { testOnly(); recover(p); }
        var original = p.getInventory().getContents();
        var after = InventoryTrade.plan(original, p.getInventory().getStorageContents().length, entry, amount, sell, item -> eligibleSale(item,entry));
        long balance=commit(p,entry,amount,sell,total,original,after);
        String message = prefix() + p.getName() + (sell ? " 出售 " : " 购买 ") + entry.key() + " x" + amount
                + (sell ? "，+" : "，-") + FishMoney.format(total) + " 🐟；余额 " + FishMoney.format(balance) + " 🐟";
        announce(sender,p,message);
    }
    private boolean eligibleSale(ItemStack item,Catalog.Entry entry) {
        var data=item.getItemMeta().getPersistentDataContainer();
        return !data.has(new NamespacedKey("moyumine","kit")) && (testMode || entry.oreKey().equals(data.get(new NamespacedKey("moyumine","ore"),PersistentDataType.STRING)));
    }
    private void sellAll(CommandSender sender,String[] args) throws Exception {
        if(!console(sender))throw new IllegalArgumentException("sellall 仅允许服务器控制台执行");
        if(args.length!=3)throw new IllegalArgumentException("用法: fishshop sellall PLAYER ITEM");
        Player p=player(args[1]);prepare(p);
        var entry=catalog.find("sell",args[2]);
        if(entry==null)throw new IllegalArgumentException("未配置收购此矿物");
        var contents=p.getInventory().getContents();int quantity=0;
        for(int slot=0;slot<contents.length&&quantity<maxAmount;slot++) {
            if(slot>=p.getInventory().getStorageContents().length&&slot!=40)continue;
            var item=contents[slot];
            if(item!=null&&item.getType()==entry.material()&&eligibleSale(item,entry))
                quantity+=Math.min(maxAmount-quantity,item.getAmount());
        }
        if(quantity==0)throw new IllegalArgumentException("背包中没有可出售的 "+entry.key());
        trade(sender,new String[]{"sell",p.getName(),entry.key(),Integer.toString(quantity)});
    }
    long commit(Player p,Catalog.Entry entry,int amount,boolean sell,long total,ItemStack[] original,ItemStack[] after) throws Exception {
        long balance;
        if (testMode) {
            String id = p.getUniqueId().toString();
            balance = test.trade(id, entry.key(), amount, entry.limit(), sell ? total : -total,
                    ItemStack.serializeItemsAsBytes(original), ItemStack.serializeItemsAsBytes(after));
            p.getInventory().setContents(after);
            p.saveData();
            test.finish(id);
        } else {
            balance = live().trade(p, entry, amount, sell, after);
            p.getInventory().setContents(after);
        }
        return balance;
    }
    private void announce(CommandSender sender,Player p,String message) {
        sender.sendMessage(message);
        p.sendMessage(message);
        getLogger().info(message);
    }
    private void repair(CommandSender sender,String[] args) throws Exception {
        if(!console(sender))throw new IllegalArgumentException("repair 仅允许服务器控制台执行");
        if(args.length!=3||!args[2].equalsIgnoreCase("hand"))throw new IllegalArgumentException("用法: fishshop repair PLAYER hand");
        Player p=player(args[1]);
        if(p.isDead())throw new IllegalArgumentException("玩家死亡中，不能修理");
        if(testMode){testOnly();recover(p);}
        var item=p.getInventory().getItemInMainHand();
        if(item.getType().isAir())throw new IllegalArgumentException("请将需要修理的装备拿在主手");
        if(item.getItemMeta().getPersistentDataContainer().has(new NamespacedKey("moyumine","kit")))
            throw new IllegalArgumentException("初始装备不提供付费修理");
        var price=catalog.find("repair",item.getType().name());
        if(price==null)throw new IllegalArgumentException("这件物品没有配置修理服务");
        var original=p.getInventory().getContents();
        var after=InventoryTrade.repair(original,p.getInventory().getHeldItemSlot());
        var service=new Catalog.Entry("repair_"+price.key(),price.material(),price.price(),0,price.oreKey());
        long balance=commit(p,service,1,false,price.price(),original,after);
        announce(sender,p,prefix()+p.getName()+" 已修满主手装备 "+price.key()+"，-"+FishMoney.format(price.price())+" 🐟；余额 "+FishMoney.format(balance)+" 🐟");
    }
    private void recover(Player p) throws Exception {
        String id = p.getUniqueId().toString();
        var pending = test.pending(id);
        if (pending == null) return;
        byte[] current = ItemStack.serializeItemsAsBytes(p.getInventory().getContents());
        if (!Arrays.equals(current, pending.before()) && !Arrays.equals(current, pending.after()))
            throw new IllegalStateException("未完成测试交易的背包与快照不一致，已冻结该玩家交易，请检查 test-balances.db 的 pending 记录");
        p.getInventory().setContents(ItemStack.deserializeItemsFromBytes(pending.after()));
        p.saveData();
        test.finish(id);
    }
    void prepare(Player p) throws Exception { if (testMode) { testOnly(); recover(p); } }
    @EventHandler public void quit(PlayerQuitEvent event) { if (enchanting != null) enchanting.clear(event.getPlayer()); }
    @EventHandler public void join(PlayerJoinEvent event) {
        if (!testMode) return;
        Bukkit.getScheduler().runTask(this, () -> {
            if (!event.getPlayer().isOnline()) return;
            try { testOnly(); recover(event.getPlayer()); }
            catch (Exception e) { event.getPlayer().sendMessage(prefix() + e.getMessage()); getLogger().log(Level.WARNING, "Recover test trade", e); }
        });
    }
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        try {
            if (args.length == 0) { help(sender); return true; }
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "sell", "shop" -> { args[0] = args[0].toLowerCase(Locale.ROOT); trade(sender, args); }
                case "sellall" -> sellAll(sender,args);
                case "repair" -> repair(sender,args);
                case "fumo", "enchant", "forge", "confirm" -> {
                    if (!console(sender)) throw new IllegalArgumentException("附魔工坊交易仅允许控制台或 NPC 执行");
                    String action = args[0].toLowerCase(Locale.ROOT);
                    int expected = Set.of("fumo", "forge").contains(action) ? 2 : 3;
                    if (args.length != expected) throw new IllegalArgumentException("用法: fishshop fumo PLAYER | enchant PLAYER ENCHANTMENT | forge PLAYER | confirm PLAYER TOKEN");
                    Player p = player(args[1]);
                    switch (action) {
                        case "fumo" -> enchanting.menu(p);
                        case "enchant" -> enchanting.quote(p, args[2]);
                        case "forge" -> enchanting.quote(p, "repair");
                        case "confirm" -> enchanting.confirm(p, args[2]);
                    }
                }
                case "modify" -> {
                    permission(sender, "moyu.fishshop.modify");
                    if (args.length != 4) throw new IllegalArgumentException("用法: /fishshop modify sell|shop|repair ITEM FISH");
                    var e = catalog.modify(args[1].toLowerCase(Locale.ROOT), args[2], args[3]);
                    if(dialogs!=null)dialogs.refresh();
                    sender.sendMessage(prefix() + "已保存并生效: " + args[1] + " " + e.key() + " = " + FishMoney.format(e.price()) + " 🐟/个");
                }
                case "reload" -> {
                    permission(sender, "moyu.fishshop.modify");
                    enchanting.catalog().reload();enchanting.invalidate();
                    catalog.reload();if(dialogs!=null)dialogs.refresh();sender.sendMessage(prefix() + "价格、附魔规则与商店对话框已重载；运行模式需要重启才能切换");
                }
                case "list" -> {
                    if (args.length != 2) throw new IllegalArgumentException("用法: /fishshop list sell|shop|repair");
                    for (var e : catalog.list(args[1].toLowerCase(Locale.ROOT))) sender.sendMessage(prefix() + e.key() + " (" + e.material() + ") = " + FishMoney.format(e.price()) + " 🐟/个" + (e.limit() > 0 ? " 限购 " + e.limit() : ""));
                }
                case "balance" -> {
                    Player p;
                    if (args.length == 1 && sender instanceof Player self) p = self;
                    else if (args.length == 2) { permission(sender, "moyu.fishshop.modify"); p = player(args[1]); }
                    else throw new IllegalArgumentException("用法: /fishshop balance [PLAYER]");
                    sender.sendMessage(prefix() + p.getName() + " 余额 " + FishMoney.format(balance(p)) + " 🐟");
                }
                case "test" -> {
                    permission(sender, "moyu.fishshop.test"); testOnly();
                    if (args.length == 3 && args[1].equals("reset")) {
                        Player p = player(args[2]); recover(p); test.reset(p.getUniqueId().toString());
                        sender.sendMessage(prefix() + p.getName() + " 的测试余额和限购计数已重置，背包未变");
                        break;
                    }
                    if (args.length != 4 || !Set.of("set", "add").contains(args[1])) throw new IllegalArgumentException("用法: /fishshop test set|add PLAYER FISH");
                    Player p = player(args[2]); recover(p);
                    long value = FishMoney.parse(args[3]);
                    if (args[1].equals("add")) value = Math.addExact(value, balance(p));
                    test.set(p.getUniqueId().toString(), value);
                    sender.sendMessage(prefix() + p.getName() + " 测试余额设为 " + FishMoney.format(value) + " 🐟，不能转出");
                }
                case "status" -> {
                    permission(sender, "moyu.fishshop.modify");
                    sender.sendMessage(prefix() + "MoyuFishShop " + getDescription().getVersion() + "; mode=" + (testMode ? "test" : "live")
                            + "; live-provider=" + (Bukkit.getServicesManager().load(LiveEconomy.class) != null));
                    for (var world : Bukkit.getWorlds()) sender.sendMessage(world.getName() + ": view-distance=" + world.getViewDistance()
                            + ", simulation-distance=" + world.getSimulationDistance());
                }
                default -> help(sender);
            }
        } catch (IllegalArgumentException | ArithmeticException e) {
            sender.sendMessage(prefix() + e.getMessage());
            if (console(sender) && args.length >= 2 && Set.of("sell", "sellall", "shop", "repair", "fumo", "enchant", "forge", "confirm").contains(args[0].toLowerCase(Locale.ROOT))) {
                Player p = Bukkit.getPlayerExact(args[1]);
                if (p != null) p.sendMessage(prefix() + "交易失败: " + e.getMessage());
            }
        } catch (Exception e) {
            sender.sendMessage(prefix() + "操作未完成，请查看服务器日志；有待恢复交易时不会接受新交易");
            getLogger().log(Level.SEVERE, "FishShop command failed", e);
        }
        return true;
    }
    private void help(CommandSender sender) {
        sender.sendMessage(prefix() + "/fishshop list sell|shop|repair | balance [PLAYER]");
        if (sender.hasPermission("moyu.fishshop.modify")) sender.sendMessage("/fishshop modify sell|shop|repair ITEM FISH | reload | status");
        if (testMode && sender.hasPermission("moyu.fishshop.test")) sender.sendMessage("/fishshop test set|add PLAYER FISH | test reset PLAYER (测试余额，不能转出)");
        if (console(sender)) sender.sendMessage("fishshop sell|shop PLAYER ITEM AMOUNT | sellall PLAYER ITEM | fishshop repair PLAYER hand");
        if (console(sender)) sender.sendMessage("fishshop fumo PLAYER | enchant PLAYER ENCHANTMENT | forge PLAYER (打开确认界面，不直接扣款)");
    }
    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> values = new ArrayList<>();
        if (args.length == 1) {
            values.addAll(List.of("list", "balance"));
            if (console(sender)) values.addAll(List.of("sell", "sellall", "shop", "repair", "fumo", "enchant", "forge"));
            if (sender.hasPermission("moyu.fishshop.modify")) values.addAll(List.of("modify", "reload", "status"));
            if (testMode && sender.hasPermission("moyu.fishshop.test")) values.add("test");
        } else if (args.length == 2 && Set.of("list", "modify").contains(args[0])) values.addAll(List.of("sell", "shop", "repair"));
        else if (args.length == 3 && args[0].equals("modify") && sender.hasPermission("moyu.fishshop.modify") && Set.of("sell", "shop", "repair").contains(args[1]))
            catalog.list(args[1]).forEach(e -> values.add(e.key()));
        else if (args.length == 3 && console(sender) && Set.of("sell", "shop").contains(args[0])) catalog.list(args[0]).forEach(e -> values.add(e.key()));
        else if (args.length == 3 && console(sender) && args[0].equals("repair"))values.add("hand");
        else if (args.length == 2 && args[0].equals("test") && sender.hasPermission("moyu.fishshop.test")) values.addAll(List.of("set", "add", "reset"));
        String part = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return values.stream().filter(v -> v.startsWith(part)).toList();
    }
}
