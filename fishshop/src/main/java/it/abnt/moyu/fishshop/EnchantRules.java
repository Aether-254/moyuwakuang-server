package it.abnt.moyu.fishshop;

/** Pure transitions; the caller commits payment and the resulting item together. */
public final class EnchantRules {
    private EnchantRules() {}
    public record State(int failures, boolean broken, int repairs) {
        public State {
            if (failures < 0 || repairs < 0 || (!broken && repairs != 0)) throw new IllegalArgumentException("Invalid forge state");
        }
    }
    public record Outcome(int level, State state, boolean success) {}
    public static Outcome upgrade(int level, int maximum, State state, int downgradeFrom, int breakAfter,
                                  boolean consecutive, double chance, double roll) {
        if (level < 0 || level >= maximum || state.broken())
            throw new IllegalArgumentException("Equipment cannot be upgraded");
        if (downgradeFrom < 1 || breakAfter < 1) throw new IllegalArgumentException("Invalid thresholds");
        boolean success = success(chance, roll);
        int failures = success ? (consecutive ? 0 : state.failures()) : Math.addExact(state.failures(), 1);
        int next = success ? level + 1 : (level >= downgradeFrom ? level - 1 : level);
        return new Outcome(next, new State(failures, !success && failures >= breakAfter, 0), success);
    }
    public static Outcome repair(int level, State state, int required, double chance, double roll) {
        if (!state.broken() || required < 1) throw new IllegalArgumentException("Equipment does not need forging");
        boolean success = success(chance, roll);
        int progress = state.repairs() + (success ? 1 : 0);
        State next = progress >= required ? new State(0, false, 0) : new State(state.failures(), true, progress);
        return new Outcome(level, next, success);
    }
    private static boolean success(double chance, double roll) {
        if (!Double.isFinite(chance) || chance < 0 || chance > 1 || !Double.isFinite(roll) || roll < 0 || roll >= 1)
            throw new IllegalArgumentException("Invalid probability");
        return roll < chance;
    }
}
