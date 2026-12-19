package it.abnt.moyu.game;

import io.papermc.paper.scoreboard.numbers.NumberFormat;
import it.abnt.moyu.Money;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

import java.util.List;

/** Sidebar with balance, active time left and the unreserved pool. */
public final class Hud {
    private final Game game;

    public Hud(Game game) {
        this.game = game;
    }

    public void show(Player p) {
        Scoreboard sb = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective o = sb.registerNewObjective("moyu", Criteria.DUMMY, Game.mm("<gold>摸鱼挖矿</gold>"));
        o.setDisplaySlot(DisplaySlot.SIDEBAR);
        o.numberFormat(NumberFormat.blank());
        p.setScoreboard(sb);
    }

    public void update(Player p, Session s, long balance, long pool, long now) {
        Objective o = p.getScoreboard().getObjective("moyu");
        if (o == null) {
            show(p);
            o = p.getScoreboard().getObjective("moyu");
        }
        String status;
        if (s.taggedAt(now)) status = "§c战斗中 " + ((s.combatUntil - now) / 1000 + 1) + "s";
        else if (s.protectedAt(now)) status = "§a保护中 " + ((s.protectedUntil - now) / 1000 + 1) + "s";
        else if (game.inSafeZone(p.getLocation())) status = "§a安全区";
        else status = "§7PVP 区";
        List<String> lines = List.of(
                "§f余额 §e" + Money.format(balance) + "🐟",
                game.cfg().unlimitedTime ? "§f时间 §b不限时" : "§f剩余 §b" + Game.clock(s.remainingMs()),
                game.cfg().unlimitedPool ? "§7见好就收" : "§f奖池 §6" + Money.format(pool) + "🐟",
                status,
                game.inSellZone(p.getLocation()) ? "§7/sell 卖 /shop 买" : "§7/cashout 收手");
        Scoreboard sb = p.getScoreboard();
        for (String entry : sb.getEntries()) {
            if (!lines.contains(entry)) sb.resetScores(entry);
        }
        for (int i = 0; i < lines.size(); i++) o.getScore(lines.get(i)).setScore(lines.size() - i);
    }
}
