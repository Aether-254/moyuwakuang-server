package it.abnt.moyu.game;

import org.bukkit.Location;
import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;

/** A logged-in player's live state. Lives only while they are connected and bound to an account. */
public final class Session {
    public final UUID uuid;
    public final String ldId;
    public final String username;

    final PlayClock clock;
    boolean respawning;
    long protectedUntil;
    /** Spawn protection also ends when walking away from spawn; portal protection does not. */
    boolean spawnProtection;
    long combatUntil;
    Location lastSafe;
    BukkitTask cashout;

    Session(UUID uuid, String ldId, String username, long remainingMs, long now) {
        this.uuid = uuid;
        this.ldId = ldId;
        this.username = username;
        this.clock = new PlayClock(remainingMs, now);
    }

    public boolean protectedAt(long now) {
        return now < protectedUntil;
    }

    public boolean taggedAt(long now) {
        return now < combatUntil;
    }

    public long remainingMs() {
        return clock.remainingMs();
    }
}
