package it.abnt.moyu;

import it.abnt.moyu.db.AuthStore;
import it.abnt.moyu.db.Db;
import it.abnt.moyu.db.Ledger;
import it.abnt.moyu.db.PayoutStore;
import it.abnt.moyu.db.PlayerStore;
import it.abnt.moyu.db.RegenStore;
import it.abnt.moyu.game.CoinManager;
import it.abnt.moyu.game.Game;
import it.abnt.moyu.game.GameListener;
import it.abnt.moyu.game.Hud;
import it.abnt.moyu.game.Keys;
import it.abnt.moyu.game.Market;
import it.abnt.moyu.game.Menus;
import it.abnt.moyu.game.OreListener;
import it.abnt.moyu.game.Session;
import it.abnt.moyu.hb.HbClient;
import it.abnt.moyu.hb.PayoutWorker;
import it.abnt.moyu.web.WebServer;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.logging.Level;

public final class MoyuMine extends JavaPlugin {
    private Db db;
    private Game game;
    private Market market;
    private Menus menus;
    private PayoutWorker payoutWorker;
    private PayoutStore payoutStore;
    private WebServer web;
    private EditGate editGate;

    /** Map-editing server: only the login gate and the login page; no game, world rules, zones or payouts. */
    private void startEditMode(GameConfig cfg, AuthStore auth, PlayerStore players, Ledger ledger) {
        editGate = new EditGate(this, cfg, auth);
        Bukkit.getPluginManager().registerEvents(editGate, this);
        web = new WebServer(cfg, auth, players, ledger, payoutStore, new HbClient(cfg.hbBaseUrl, ""), getLogger());
        try {
            web.start();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Login page failed to start", e);
        }
        getLogger().warning("MODE: EDIT. Only " + cfg.adminLdIds + " may enter, as OP builders. No game is running.");
        for (Player p : Bukkit.getOnlinePlayers()) p.kick(net.kyori.adventure.text.Component.text("编辑服重启了，请重新登录"));
    }
    private it.abnt.moyu.zones.ZoneMap zones;
    private it.abnt.moyu.zones.ResetSnapshot snapshot;
    private it.abnt.moyu.zones.ZoneRefresher refresher;

    /** Zones painted with the Moyu Zones mod. Returns false when they exist but cannot be used safely. */
    private boolean startZones(Ledger ledger, CoinManager coins, OreListener ores) {
        var c = getConfig();
        if (!c.getBoolean("zones.enabled", true)) return true;
        java.nio.file.Path base = Bukkit.getWorlds().getFirst().getWorldFolder().toPath();
        zones = new it.abnt.moyu.zones.ZoneMap(base.resolve(c.getString("zones.file", "moyu/zones.dat")), getLogger());
        try {
            if (!zones.load()) return true;
            snapshot = new it.abnt.moyu.zones.ResetSnapshot(getDataFolder().toPath().resolve("zones-reset-snapshot.dat"));
            if (snapshot.exists()) {
                snapshot.load();
            } else {
                snapshot.capture(zones);
                snapshot.save();
                getLogger().info("Took reset snapshot of " + snapshot.size() + " breakable_and_reset blocks");
            }
            var gen = new it.abnt.moyu.zones.OreGenerator(c.getConfigurationSection("zones.dimensions"));
            refresher = new it.abnt.moyu.zones.ZoneRefresher(zones, gen, snapshot, coins, ledger, getLogger(),
                    c.getInt("zones.refresh-seconds", 300), c.getInt("zones.warn-seconds", 30),
                    c.getInt("zones.blocks-per-tick", 12000), c.getInt("zones.pocket-radius", 2));
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Zones are present but unusable; not starting", e);
            return false;
        }
        ores.useZones(zones);
        Bukkit.getPluginManager().registerEvents(new it.abnt.moyu.zones.ZoneProtection(zones), this);
        Bukkit.getScheduler().runTaskTimer(this, refresher::tick, 40L, 1L);
        return true;
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // OP comes only from a verified staff login (see Game.staffLogin); wipe whatever ops.json holds.
        for (org.bukkit.OfflinePlayer op : Bukkit.getOperators()) op.setOp(false);
        Keys.init(this);
        GameConfig cfg;
        try {
            cfg = new GameConfig(getConfig());
            getDataFolder().mkdirs();
            db = new Db(getDataFolder().toPath().resolve("moyu.db"));
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Bad config or database, disabling", e);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        Ledger.Clock clock = System::currentTimeMillis;
        Ledger ledger = new Ledger(db, clock);
        try {
            ledger.init(cfg.eventId, cfg.poolCents);
            if (!ledger.audit().ok()) throw new IllegalStateException("Ledger conservation check failed");
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Ledger cannot be opened; no game or payouts started", e);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        PlayerStore players = new PlayerStore(db, clock);
        if (System.currentTimeMillis() >= cfg.deadlineMs && !ledger.ended()) {
            Ledger.Audit a = ledger.audit();
            if (a.pool() == a.total() && players.playingIds().isEmpty()) {
                // Nobody has played yet, so a past deadline is almost certainly a typo. Ending now would
                // burn this event.id for good, so refuse instead.
                getLogger().severe("event.deadline is already in the past and this event has not started. Fix the date; not starting.");
                Bukkit.getPluginManager().disablePlugin(this);
                return;
            }
            getLogger().warning("event.deadline passed while the server was down; the event will be settled on the first tick.");
        }
        AuthStore auth = new AuthStore(db, clock);
        payoutStore = new PayoutStore(db, clock);
        if (cfg.editMode) {
            startEditMode(cfg, auth, players, ledger);
            return;
        }
        RegenStore regen = new RegenStore(db);

        HbClient hb = new HbClient(cfg.hbBaseUrl, cfg.hbApiKey);
        payoutWorker = new PayoutWorker(payoutStore, hb, msg -> getLogger().warning(msg), getConfig().getBoolean("hb.dry-run", false));
        if (payoutWorker.dryRun()) getLogger().warning("hb.dry-run is ON: payouts are validated by the red-envelope API but NOT transferred (rehearsal)");
        checkHb(hb, ledger, cfg);

        game = new Game(this, cfg, ledger, players, auth, payoutWorker);
        CoinManager coins = new CoinManager(game, ledger);
        game.wire(coins, new Hud(game));
        market = new Market(game);
        menus = new Menus(game, market);
        OreListener ores = new OreListener(this, game, regen);

        var pm = Bukkit.getPluginManager();
        pm.registerEvents(new GameListener(this, game), this);
        pm.registerEvents(coins, this);
        pm.registerEvents(ores, this);
        pm.registerEvents(menus, this);
        it.abnt.moyu.game.ChatLinks chatLinks = new it.abnt.moyu.game.ChatLinks(game);
        pm.registerEvents(chatLinks, this);
        Bukkit.getScheduler().runTaskTimer(this, () -> chatLinks.refresh(Bukkit.getOnlinePlayers()), 20L, 20L);

        applyWorldRules();
        if (!startZones(ledger, coins, ores)) {
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }
        coins.spawnAllLoaded();
        Bukkit.getScheduler().runTaskTimer(this, game::tick, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, ores::regenTick, 100L, 100L);
        payoutWorker.start();

        web = new WebServer(cfg, auth, players, ledger, payoutStore, hb, getLogger());
        try {
            web.start();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Login page failed to start", e);
        }

        Ledger.Audit a = ledger.audit();
        getLogger().info("Pool " + Money.format(a.pool()) + " / " + Money.format(a.total()) + ", audit " + (a.ok() ? "OK" : "MISMATCH " + a));
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.isOp()) game.enterLimbo(p);
        }
        if (Bukkit.getPluginManager().isPluginEnabled("MoyuFishShop"))
            it.abnt.moyu.game.FishShopIntegration.register(this, game);
    }

    private void checkHb(HbClient hb, Ledger ledger, GameConfig cfg) {
        if (!hb.configured()) {
            getLogger().severe("HB_API_KEY is not set. Web login is unavailable and payouts are paused.");
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                var b = hb.balance();
                long available = Money.parse(b.get("available").getAsString());
                boolean canTransfer = b.get("canTransfer").getAsBoolean();
                getLogger().info("Red-envelope account " + b.getAsJsonObject("owner").get("username").getAsString()
                        + ": available " + Money.format(available) + ", canTransfer=" + canTransfer);
                if (!canTransfer) getLogger().severe("The red-envelope account cannot transfer: " + b.get("reason"));
                Ledger.Audit a = ledger.audit();
                var key = b.has("apiKey") && b.get("apiKey").isJsonObject() ? b.getAsJsonObject("apiKey") : null;
                boolean noDailyLimit = key == null || !key.has("dailyLimit") || key.get("dailyLimit").isJsonNull();
                if (cfg.unlimitedPool) {
                    // No pool: nothing in the game caps total payouts, so the key's daily limit is the only budget.
                    if (noDailyLimit) {
                        getLogger().severe("NO PRIZE POOL and this red-envelope key has NO daily limit: total payouts are uncapped. "
                                + "Set a daily limit on the key at hb.lafi.sh before opening.");
                    } else {
                        getLogger().warning("No prize pool: payouts are capped only by the key's daily limit "
                                + key.get("dailyLimit").getAsString() + " (used today " + key.get("usedToday").getAsString() + ")");
                    }
                }
                long owed = cfg.unlimitedPool ? a.balances() + a.ground() : a.total() - payoutStore.sentTotal();
                if (available < owed) {
                    getLogger().severe("Red-envelope balance " + Money.format(available) + " is below what may still be owed "
                            + Money.format(owed) + ". Top it up before opening.");
                }
            } catch (Exception e) {
                getLogger().log(Level.SEVERE, "Could not reach the red-envelope API", e);
            }
        });
    }

    @SuppressWarnings({"deprecation", "removal"})
    private void applyWorldRules() {
        for (World w : Bukkit.getWorlds()) {
            w.setDifficulty(Difficulty.HARD);
            w.setPVP(true);
            w.setGameRule(GameRule.MOB_GRIEFING, false);
            w.setGameRule(GameRule.DO_INSOMNIA, false);
            w.setGameRule(GameRule.DO_FIRE_TICK, false);
            w.setGameRule(GameRule.KEEP_INVENTORY, false);
            w.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        }
    }

    @Override
    public void onDisable() {
        if (game != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                Session s = game.session(p);
                if (s != null) game.quit(p);
            }
        }
        if (game != null) game.revokeAllStaff();
        if (editGate != null) editGate.revokeAll();
        if (web != null) web.close();
        if (payoutWorker != null) payoutWorker.close();
        if (db != null) {
            try {
                db.close();
            } catch (Exception e) {
                getLogger().log(Level.WARNING, "db close", e);
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName();
        if (editGate != null) {
            if (name.equals("login") && sender instanceof Player p) {
                if (args.length != 1) p.sendMessage("用法：/login 登录码");
                else editGate.login(p, args[0]);
            } else {
                sender.sendMessage("编辑服只有 /login");
            }
            return true;
        }
        if (game == null) return true;
        if (name.equals("moyu")) return admin(sender, args);
        if (!(sender instanceof Player p)) {
            sender.sendMessage("players only");
            return true;
        }
        switch (name) {
            case "login" -> {
                if (args.length != 1) p.sendMessage(Game.mm("<yellow>用法：/login 登录码</yellow>"));
                else game.login(p, args[0]);
            }
            case "cashout" -> game.startCashout(p, args.length > 0 && (args[0].equalsIgnoreCase("confirm") || args[0].equals("确认")));
            case "shop" -> menus.openShop(p);
            case "sell" -> {
                if (args.length > 0 && args[0].equalsIgnoreCase("all")) market.sellAll(p);
                else menus.openSell(p);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (args.length == 0 || args[0].equals("status")) {
            Ledger.Audit a = game.ledger().audit();
            sender.sendMessage("total " + Money.format(a.total()) + " | pool " + Money.format(a.pool())
                    + " | balances " + Money.format(a.balances()) + " | ground " + Money.format(a.ground())
                    + " | payouts " + Money.format(a.payouts()) + " | " + (a.ok() ? "OK" : "MISMATCH"));
            sender.sendMessage("market closed: " + game.ledger().marketClosed() + " | ended: " + game.ledger().ended()
                    + " | online sessions: " + game.sessions().size());
            sender.sendMessage("payouts pending " + payoutStore.byStatus("pending").size() + ", sent "
                    + payoutStore.byStatus("sent").size() + ", failed " + payoutStore.byStatus("failed").size()
                    + ", blocked " + payoutStore.byStatus("blocked").size());
            return true;
        }
        switch (args[0]) {
            case "payouts" -> {
                if (args.length > 1 && args[1].equals("retry")) {
                    sender.sendMessage("requeued " + payoutWorker.retryFailed() + " (original API key only; blocked orders need reconciliation)");
                    payoutWorker.kick();
                } else {
                    for (String status : List.of("failed", "blocked")) {
                        for (PayoutStore.Payout p : payoutStore.byStatus(status)) {
                            sender.sendMessage("[" + status + "] " + p.outNo() + " " + p.username() + " " + Money.format(p.cents()) + " — " + p.lastError());
                        }
                    }
                }
            }
            case "end" -> {
                if (args.length > 1 && args[1].equals("confirm")) game.endEvent();
                else sender.sendMessage("This settles EVERY player and closes the event. Run /moyu end confirm");
            }
            case "zones" -> {
                String sub = args.length > 1 ? args[1] : "status";
                if (zones == null || !zones.enabled() || refresher == null) {
                    sender.sendMessage("zones are off (no " + (zones == null ? "zones file" : zones.file()) + ")");
                } else if (sub.equals("refresh")) {
                    refresher.refreshNow();
                    sender.sendMessage("refresh started");
                } else if (sub.equals("snapshot")) {
                    if (refresher.running()) {
                        sender.sendMessage("a refresh is running; try again when it finishes");
                    } else {
                        snapshot.capture(zones);
                        try {
                            snapshot.save();
                            sender.sendMessage("reset snapshot retaken: " + snapshot.size() + " blocks");
                        } catch (java.io.IOException e) {
                            sender.sendMessage("snapshot save failed: " + e.getMessage());
                        }
                    }
                } else {
                    sender.sendMessage("zones file " + zones.file() + " | reset snapshot " + snapshot.size() + " blocks | "
                            + (refresher.running() ? "refreshing now" : "next refresh in " + refresher.secondsLeft() + "s"));
                }
            }
            default -> sender.sendMessage("/moyu [status | payouts [retry] | end confirm | zones [status|refresh|snapshot]]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equals("moyu") && args.length == 1) return List.of("status", "payouts", "end", "zones");
        if (command.getName().equals("moyu") && args.length == 2 && args[0].equals("zones")) return List.of("status", "refresh", "snapshot");
        if (command.getName().equals("cashout") && args.length == 1) return List.of("confirm");
        return List.of();
    }
}
