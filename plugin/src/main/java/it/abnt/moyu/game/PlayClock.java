package it.abnt.moyu.game;

/** One connection's active time. Rejoining creates a new clock from the saved remainder. */
public final class PlayClock {
    private long remainingMs;
    private long lastMs;

    public PlayClock(long remainingMs, long monotonicMs) {
        this.remainingMs = Math.max(0, remainingMs);
        lastMs = monotonicMs;
    }

    public long advance(long monotonicMs) {
        if (monotonicMs > lastMs) {
            remainingMs = Math.max(0, remainingMs - (monotonicMs - lastMs));
            lastMs = monotonicMs;
        }
        return remainingMs;
    }

    public long remainingMs() { return remainingMs; }
}
