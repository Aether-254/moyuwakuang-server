package it.abnt.moyu.game;

import it.abnt.moyu.GameConfig;
import it.abnt.moyu.Money;
import it.abnt.moyu.db.AuthStore;
import it.abnt.moyu.db.Ledger;
import it.abnt.moyu.db.PlayerStore;
import it.abnt.moyu.hb.PayoutWorker;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/** Owns sessions, the per-player clock, settlement and the end of the event. Main thread only. */
public final class Game {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Plugin plugin;
    private final GameConfig cfg;
    private final Ledger ledger;
    private final PlayerStore players;
    private final AuthStore auth;
    private final PayoutWorker payouts;
    private final Logger log;

    private final Map<UUID, Session> byUuid = new HashMap<>();
    private final Map<String, UUID> byLdId = new HashMap<>();
    private final Map<UUID, Deque<Long>> loginAttempts = new HashMap<>();
    /** Verified staff: Minecraft UUID → LINUX DO id. */
    private final Map<UUID, String> staff = new HashMap<>();
    /** Verified staff: Minecraft UUID → LINUX DO username, for chat profile links. */
    private final Map<UUID, String> staffNames = new HashMap<>();
    private CoinManager coins;
    private Hud hud;
    private long lastBodySave;

    public Game(Plugin plugin, GameConfig cfg, Ledger ledger, PlayerStore players, AuthStore auth, PayoutWorker payouts) {
        this.plugin = plugin;
        this.cfg = cfg;
        this.ledger = ledger;
        this.players = players;
        this.auth = auth;
        this.payouts = payouts;
        this.log = plugin.getLogger();
    }

    public void wire(CoinManager coins, Hud hud) {
        this.coins = coins;
        this.hud = hud;
    }

    public static Component mm(String s) {
        return MM.deserialize(s);
    }

    public GameConfig cfg() {
        return cfg;
    }

    public Ledger ledger() {
        return ledger;
    }

    public PlayerStore players() {
        return players;
    }

    public Session session(Player p) {
        return byUuid.get(p.getUniqueId());
    }

    public Collection<Session> sessions() {
        return byUuid.values();
    }

    public static long now() {
        return System.currentTimeMillis();
    }

    private static long monotonicMs() { return System.nanoTime() / 1_000_000L; }

    public Session activeSession(Player p) {
        Session s = session(p);
        if (s == null || s.respawning || p.isDead()) return null;
        tickClock(s);
        if (s.remainingMs() == 0) {
            settle(s, "本局时间到了，自动收手");
            return null;
        }
        return s;
    }

    // ---- joining -------------------------------------------------------------------------

    /** A fresh connection: park it in limbo until it proves who it is. */
    public void enterLimbo(Player p) {
        p.getInventory().clear();
        p.setGameMode(GameMode.ADVENTURE);
        p.setInvulnerable(true);
        p.teleport(cfg.limbo);
        refreshVisibility();
        p.sendMessage(mm("<gold>欢迎来到摸鱼挖矿</gold>"));
        p.sendMessage(mm("<gray>1. 打开 <aqua>" + cfg.publicUrl + "</aqua> 用 LINUX DO 登录，拿一个登录码</gray>"));
        p.sendMessage(mm("<gray>2. 在这里输入 <yellow>/login 登录码</yellow></gray>"));
    }

    public void login(Player p, String code) {
        if (byUuid.containsKey(p.getUniqueId())) {
            p.sendMessage(mm("<yellow>你已经登录了</yellow>"));
            return;
        }
        if (!allowAttempt(p.getUniqueId())) {
            p.kick(mm("<red>登录码试太多次了，稍后再来</red>"));
            return;
        }
        if (staff.containsKey(p.getUniqueId())) {
            p.sendMessage(mm("<yellow>你已经以管理员身份登录了</yellow>"));
            return;
        }
        Optional<AuthStore.Identity> who = auth.consumeCode(code);
        if (who.isEmpty()) {
            p.sendMessage(mm("<red>登录码不对或者过期了，去网页上重新拿一个</red>"));
            return;
        }
        String ldId = who.get().ldId();
        if (cfg.isAdmin(ldId, who.get().username())) {
            staffLogin(p, who.get());
            return;
        }
        if (ledger.ended()) {
            p.sendMessage(mm("<red>活动已经结束了</red>"));
            return;
        }
        if (byLdId.containsKey(ldId)) {
            p.sendMessage(mm("<red>这个 LINUX DO 账号已经在线了</red>"));
            return;
        }
        Optional<PlayerStore.Row> row = players.get(ldId);
        boolean fresh = row.isEmpty();
        if (fresh) {
            if (ledger.marketClosed()) {
                p.sendMessage(mm("<red>奖池已经发完了，不再接受新玩家</red>"));
                return;
            }
            players.create(ldId, who.get().username(), cfg.msPerPlayer);
            row = players.get(ldId);
        } else if (!row.get().playing()) {
            p.sendMessage(mm("<red>你这局已经结算过了，每个账号只能玩一局</red>"));
            return;
        } else {
            players.updateUsername(ldId, who.get().username());
        }
        PlayerStore.Row r = row.orElseThrow();
        long now = now();
        Session s = new Session(p.getUniqueId(), ldId, who.get().username(), cfg.unlimitedTime ? cfg.msPerPlayer : r.remainingMs(), monotonicMs());
        byUuid.put(p.getUniqueId(), s);
        byLdId.put(ldId, p.getUniqueId());
        loginAttempts.remove(p.getUniqueId());

        p.setInvulnerable(false);
        p.setGameMode(GameMode.SURVIVAL);
        p.getInventory().clear();
        if (fresh || r.inventory() == null) {
            giveKit(p);
            heal(p);
            p.teleport(cfg.spawn);
            protect(s, cfg.spawnProtectSeconds, true);
        } else {
            // Coming back after a pause: same spot, same stuff, and deliberately no protection.
            p.getInventory().setContents(ItemStack.deserializeItemsFromBytes(r.inventory()));
            p.teleport(r.location() == null ? cfg.spawn : parseLocation(r.location()));
            double max = p.getAttribute(Attribute.MAX_HEALTH).getValue();
            p.setHealth(Math.max(1, Math.min(max, r.health() == null ? max : r.health())));
            p.setFoodLevel(r.food() == null ? 20 : r.food());
            p.setSaturation(r.saturation() == null ? 5f : r.saturation().floatValue());
        }
        s.lastSafe = p.getLocation();
        refreshVisibility();
        hud.show(p);
        p.sendMessage(mm("<green>登录成功 " + esc(s.username) + (cfg.unlimitedTime ? "，不限时" : "，剩余时间 " + clock(s.remainingMs())) + "，余额 "
                + Money.format(r.balance()) + "🐟</green>"));
        p.sendMessage(mm("<gray>挖矿 → 出售区 /sell 卖 → /shop 升级 → 想走了就 /cashout（或 /收手）领钱</gray>"));
        if (s.remainingMs() <= 0) settle(s, "时间到了");
        else saveBody(p, s);
    }

    private boolean allowAttempt(UUID id) {
        long now = now();
        Deque<Long> q = loginAttempts.computeIfAbsent(id, k -> new ArrayDeque<>());
        while (!q.isEmpty() && now - q.peekFirst() > 60_000) q.pollFirst();
        q.addLast(now);
        return q.size() <= 5;
    }

    /**
     * OP is tied to a LINUX DO login, never to a Minecraft name: offline mode cannot prove names,
     * so ops.json is wiped on start and on join, and OP is granted only here and revoked on quit.
     */
    private void staffLogin(Player p, AuthStore.Identity who) {
        if (staff.containsValue(who.ldId())) {
            p.sendMessage(mm("<red>这个管理员账号已经在线了</red>"));
            return;
        }
        staff.put(p.getUniqueId(), who.ldId());
        staffNames.put(p.getUniqueId(), who.username());
        loginAttempts.remove(p.getUniqueId());
        p.setOp(true);
        p.setInvulnerable(false);
        p.setGameMode(GameMode.CREATIVE);
        p.teleport(cfg.spawn);
        refreshVisibility();
        log.warning("Staff login: " + p.getName() + " as LINUX DO " + who.username() + " (" + who.ldId() + ")");
        p.sendMessage(mm("<gold>管理员登录：" + esc(who.username()) + "。已给 OP 和创造模式，不开局、不领奖，下线自动撤销</gold>"));
    }

    /** LINUX DO username of a verified player or staff member; null for anyone not logged in. */
    public String verifiedLdUsername(UUID id) {
        Session s = byUuid.get(id);
        if (s != null) return s.username;
        return staffNames.get(id);
    }
    public boolean isStaff(Player p) {
        return staff.containsKey(p.getUniqueId());
    }

    /** Revokes any OP that was not granted by a staff login in this run (crash leftovers, ops.json edits). */
    public static void revokeUnverifiedOp(Player p) {
        if (p.isOp()) p.setOp(false);
    }

    public void revokeAllStaff() {
        for (UUID id : staff.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.setOp(false);
        }
        staff.clear();
        staffNames.clear();
    }

    /** Disconnect: freeze the clock and stash the body under the LINUX DO account. */
    public void quit(Player p) {
        loginAttempts.remove(p.getUniqueId());
        staffNames.remove(p.getUniqueId());
        if (staff.remove(p.getUniqueId()) != null) {
            p.setOp(false);
            return;
        }
        Session s = byUuid.remove(p.getUniqueId());
        if (s == null) return;
        byLdId.remove(s.ldId);
        tickClock(s);
        cancelCashout(s, null);
        saveBody(p, s);
        p.getInventory().clear();
        if (s.remainingMs() == 0) {
            ledger.settle(s.ldId, cfg.outNo(s.ldId));
            payouts.kick();
        }
        refreshVisibility();
    }

    public void saveBody(Player p, Session s) {
        players.saveBody(s.ldId, snapshot(p, s, p.getInventory().getContents()));
    }

    public PlayerStore.Body snapshot(Player p, Session s, ItemStack[] contents) {
        tickClock(s);
        byte[] inv;
        String loc;
        double health;
        int food;
        double sat;
        if (p.isDead() || s.respawning) {
            // Quit on the death screen: the drops already happened, so they come back as if respawned.
            inv = null;
            loc = formatLocation(cfg.spawn);
            health = 20;
            food = 20;
            sat = 5;
        } else {
            inv = ItemStack.serializeItemsAsBytes(contents);
            loc = formatLocation(p.getLocation());
            health = p.getHealth();
            food = p.getFoodLevel();
            sat = p.getSaturation();
        }
        return new PlayerStore.Body(inv, loc, health, food, sat, s.remainingMs());
    }

    // ---- per-second tick -----------------------------------------------------------------

    public void tick() {
        long now = now();
        if (now >= cfg.deadlineMs && !ledger.ended()) {
            endEvent();
            return;
        }
        boolean saveAll = now - lastBodySave > 30_000;
        if (saveAll) lastBodySave = now;
        long pool = ledger.pool();
        for (Session s : byUuid.values().toArray(new Session[0])) {
            Player p = Bukkit.getPlayer(s.uuid);
            if (p == null) continue;
            tickClock(s);
            if (s.remainingMs() <= 0) {
                settle(s, "本局时间到了，自动收手");
                continue;
            }
            if (s.spawnProtection && s.protectedAt(now)) {
                Location l = p.getLocation();
                if (l.getWorld() != cfg.spawn.getWorld() || l.distanceSquared(cfg.spawn) > sq(cfg.spawnBreakDistance)) {
                    endProtection(p, s);
                }
            }
            updateLastSafe(p, s);
            if (saveAll && !p.isDead()) saveBody(p, s);
            hud.update(p, s, ledger.balance(s.ldId), pool, now);
        }
    }

    private void tickClock(Session s) { s.clock.advance(monotonicMs()); }

    private void updateLastSafe(Player p, Session s) {
        if (p.isDead() || !p.isOnGround()) return;
        Block feet = p.getLocation().getBlock();
        Block below = feet.getRelative(0, -1, 0);
        if (feet.getType() == Material.LAVA || feet.getType() == Material.FIRE || below.getType() == Material.LAVA) return;
        if (!below.getType().isSolid()) return;
        s.lastSafe = p.getLocation();
    }

    // ---- protection & combat -------------------------------------------------------------

    public void protect(Session s, int seconds, boolean spawn) {
        s.protectedUntil = now() + seconds * 1000L;
        s.spawnProtection = spawn;
    }

    public void endProtection(Player p, Session s) {
        if (!s.protectedAt(now())) return;
        s.protectedUntil = 0;
        p.sendActionBar(mm("<yellow>保护已失效</yellow>"));
    }

    public void tag(Session s) {
        s.combatUntil = now() + cfg.combatTagSeconds * 1000L;
    }

    public boolean inSafeZone(Location l) {
        return near(l, cfg.spawn, cfg.safeRadius) || near(l, cfg.sell, cfg.safeRadius);
    }

    public boolean inSellZone(Location l) {
        return near(l, cfg.sell, cfg.safeRadius);
    }

    private static boolean near(Location a, Location b, double r) {
        return a.getWorld() == b.getWorld() && a.distanceSquared(b) <= r * r;
    }

    private static double sq(double v) {
        return v * v;
    }

    // ---- death ---------------------------------------------------------------------------

    /** Called from the death event. Drops the configured share of the balance as a ground coin. */
    public long dropOnDeath(Player p, Session s, boolean badSpot) {
        cancelCashout(s, null);
        s.respawning = true;
        s.combatUntil = 0;
        Location at = badSpot ? (s.lastSafe != null ? s.lastSafe : cfg.spawn) : p.getLocation();
        Location spot = at.getBlock().getLocation().add(0.5, 0.25, 0.5);
        Optional<Ledger.Coin> coin = ledger.dropOnDeath(s.ldId, cfg.deathDropPercent,
                spot.getWorld().getName(), spot.getX(), spot.getY(), spot.getZ(), snapshot(p, s, null));
        coin.ifPresent(coins::spawn);
        return coin.map(Ledger.Coin::cents).orElse(0L);
    }

    public void respawned(Player p, Session s) {
        giveKit(p);
        heal(p);
        protect(s, cfg.spawnProtectSeconds, true);
        s.lastSafe = cfg.spawn;
        s.respawning = false;
        saveBody(p, s);
    }

    // ---- cash-out ------------------------------------------------------------------------

    public void startCashout(Player p, boolean confirmed) {
        Session s = activeSession(p);
        if (s == null) {
            p.sendMessage(mm("<red>先 /login</red>"));
            return;
        }
        long now = now();
        if (s.taggedAt(now)) {
            p.sendMessage(mm("<red>刚打过架，还要 " + ((s.combatUntil - now) / 1000 + 1) + " 秒才能收手</red>"));
            return;
        }
        if (s.cashout != null) {
            p.sendMessage(mm("<yellow>正在收手，别动</yellow>"));
            return;
        }
        int unsold = countOres(p);
        long balance = ledger.balance(s.ldId);
        if (!confirmed && (unsold > 0 || balance == 0)) {
            if (unsold > 0) p.sendMessage(mm("<gold>背包里还有 " + unsold + " 个没卖的矿，收手后全部作废</gold>"));
            if (balance == 0) p.sendMessage(mm("<gold>你的余额是 0，收手等于直接结束这局</gold>"));
            p.sendMessage(mm("<gray>确定的话输入 <yellow><click:run_command:'/cashout confirm'>/cashout confirm</click></yellow></gray>"));
            return;
        }
        Location start = p.getLocation();
        long stand = cfg.cashoutStandSeconds * 1000L;
        long began = now;
        p.sendMessage(mm("<green>站着别动 " + cfg.cashoutStandSeconds + " 秒，受伤会打断</green>"));
        s.cashout = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Player pl = Bukkit.getPlayer(s.uuid);
            if (pl == null || byUuid.get(s.uuid) != s) {
                cancelCashout(s, null);
                return;
            }
            Location l = pl.getLocation();
            if (l.getWorld() != start.getWorld() || l.distanceSquared(start) > 0.25) {
                cancelCashout(s, "动了，收手取消");
                return;
            }
            long left = stand - (now() - began);
            if (left <= 0) {
                cancelCashout(s, null);
                settle(s, "主动收手");
            } else {
                pl.sendActionBar(mm("<green>收手中… " + (left / 1000 + 1) + "</green>"));
            }
        }, 0L, 5L);
    }

    public void cancelCashout(Session s, String why) {
        if (s.cashout == null) return;
        s.cashout.cancel();
        s.cashout = null;
        if (why != null) {
            Player p = Bukkit.getPlayer(s.uuid);
            if (p != null) p.sendMessage(mm("<red>" + why + "</red>"));
        }
    }

    public int countOres(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (Keys.ore(it) != null) n += it.getAmount();
        }
        return n;
    }

    /** Ends a live session: freeze balance into the payout queue, wipe the body, disconnect. */
    public void settle(Session s, String reason) {
        long amount = ledger.settle(s.ldId, cfg.outNo(s.ldId));
        byUuid.remove(s.uuid);
        byLdId.remove(s.ldId);
        cancelCashout(s, null);
        Player p = Bukkit.getPlayer(s.uuid);
        if (p != null) {
            p.getInventory().clear();
            p.kick(mm("<gold>" + reason + "</gold>\n<white>本局结算 <green>" + Money.format(Math.max(0, amount))
                    + " 🐟</green></white>\n<gray>正在发到你的红包站🐟额</gray>"));
        }
        log.info("settled " + s.username + " (" + s.ldId + "): " + Money.format(Math.max(0, amount)) + " — " + reason);
        payouts.kick();
    }

    /** The hard deadline. Pays everyone, online or not, then returns ground coins to the pool. */
    public void endEvent() {
        log.warning("Event deadline reached, settling everyone");
        for (Session s : byUuid.values().toArray(new Session[0])) settle(s, "活动结束");
        for (String ldId : players.playingIds()) {
            long amount = ledger.settle(ldId, cfg.outNo(ldId));
            log.info("settled offline " + ldId + ": " + Money.format(Math.max(0, amount)));
        }
        long back = ledger.endEvent();
        coins.removeAll();
        log.warning("Ground coins returned to pool: " + Money.format(back));
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.isOp()) p.kick(mm("<gold>活动结束了，谢谢参与</gold>"));
        }
        payouts.kick();
    }

    // ---- helpers -------------------------------------------------------------------------

    public ItemStack[] kitItems() {
        return cfg.kit.stream().map(spec -> Keys.tagKit(spec.stack())).toArray(ItemStack[]::new);
    }

    private void giveKit(Player p) {
        for (ItemStack it : kitItems()) {
            switch (it.getType()) {
                case LEATHER_HELMET -> p.getInventory().setHelmet(it);
                case LEATHER_CHESTPLATE -> p.getInventory().setChestplate(it);
                case LEATHER_LEGGINGS -> p.getInventory().setLeggings(it);
                case LEATHER_BOOTS -> p.getInventory().setBoots(it);
                default -> p.getInventory().addItem(it);
            }
        }
    }

    private static void heal(Player p) {
        p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
        p.setFoodLevel(20);
        p.setSaturation(5f);
        p.setFireTicks(0);
    }

    /** Players only see each other once both are logged in; limbo is invisible. */
    public void refreshVisibility() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        for (Player a : online) {
            for (Player b : online) {
                if (a == b) continue;
                boolean see = byUuid.containsKey(a.getUniqueId()) && byUuid.containsKey(b.getUniqueId()) || a.isOp();
                if (see) a.showPlayer(plugin, b);
                else a.hidePlayer(plugin, b);
            }
        }
    }

    public static String clock(long ms) {
        long sec = Math.max(0, ms) / 1000;
        return String.format("%d:%02d", sec / 60, sec % 60);
    }

    public static String esc(String s) {
        return MM.escapeTags(s);
    }

    static String formatLocation(Location l) {
        return l.getWorld().getName() + ";" + l.getX() + ";" + l.getY() + ";" + l.getZ() + ";" + l.getYaw() + ";" + l.getPitch();
    }

    Location parseLocation(String s) {
        String[] p = s.split(";");
        World w = Bukkit.getWorld(p[0]);
        if (w == null) return cfg.spawn;
        return new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]),
                Float.parseFloat(p[4]), Float.parseFloat(p[5]));
    }
}
