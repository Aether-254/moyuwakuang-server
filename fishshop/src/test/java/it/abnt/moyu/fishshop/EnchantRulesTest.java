package it.abnt.moyu.fishshop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class EnchantRulesTest {
    @ParameterizedTest @CsvSource({"0,0", "1,1", "2,2", "3,2", "4,3"})
    void failureDowngradesOnlyWhenCurrentLevelIsAtLeastThree(int level, int expected) {
        var result = EnchantRules.upgrade(level, 5, new EnchantRules.State(0, false, 0), 3, 5, false, 0, .1);
        assertEquals(expected, result.level()); assertEquals(1, result.state().failures());
        assertFalse(result.success()); assertFalse(result.state().broken());
    }
    @Test void successAddsExactlyOneLevelAndPreservesCumulativeFailures() {
        var result = EnchantRules.upgrade(3, 5, new EnchantRules.State(4, false, 0), 3, 5, false, 1, .999);
        assertEquals(4, result.level()); assertEquals(4, result.state().failures()); assertTrue(result.success());
    }
    @Test void fifthFailureBreaksWithoutDestroyingLevel() {
        var result = EnchantRules.upgrade(3, 5, new EnchantRules.State(4, false, 0), 3, 5, false, 0, 0);
        assertEquals(2, result.level()); assertTrue(result.state().broken()); assertEquals(5, result.state().failures());
        assertThrows(IllegalArgumentException.class, () -> EnchantRules.upgrade(2, 5, result.state(), 3, 5, false, 1, 0));
    }
    @Test void repairRequiresThreeSuccessesAndFailuresNeverLoseProgress() {
        var state = new EnchantRules.State(5, true, 0);
        for (int progress = 1; progress <= 2; progress++) {
            state = EnchantRules.repair(2, state, 3, 1, .5).state();
            var failed = EnchantRules.repair(2, state, 3, 0, .5);
            assertEquals(state, failed.state()); assertEquals(progress, state.repairs()); assertTrue(state.broken());
        }
        var result = EnchantRules.repair(2, state, 3, 1, .5);
        assertEquals(2, result.level()); assertEquals(new EnchantRules.State(0, false, 0), result.state());
    }
    @Test void repeatedBreakAndRepairHasNoEscalatingPenalty() {
        var state = new EnchantRules.State(0, false, 0);
        for (int cycle = 0; cycle < 100; cycle++) {
            for (int failure = 0; failure < 5; failure++) state = EnchantRules.upgrade(0, 5, state, 3, 5, false, 0, .5).state();
            assertTrue(state.broken());
            for (int repair = 0; repair < 3; repair++) state = EnchantRules.repair(0, state, 3, 1, .5).state();
            assertEquals(new EnchantRules.State(0, false, 0), state);
        }
    }
    @Test void consecutiveModeClearsOnlyOnSuccess() {
        assertEquals(0, EnchantRules.upgrade(2, 5, new EnchantRules.State(4, false, 0), 3, 5, true, 1, .2).state().failures());
        assertTrue(EnchantRules.upgrade(2, 5, new EnchantRules.State(4, false, 0), 3, 5, true, 0, .2).state().broken());
    }
    @Test void loweringThresholdDoesNotTrapHealthyItemsOutsideRepairFlow() {
        var state = new EnchantRules.State(4, false, 0);
        assertFalse(EnchantRules.upgrade(2, 5, state, 3, 3, false, 1, .5).state().broken());
        assertTrue(EnchantRules.upgrade(2, 5, state, 3, 3, false, 0, .5).state().broken());
    }
    @Test void probabilityBoundaryIsStrict() {
        var state = new EnchantRules.State(0, false, 0);
        assertTrue(EnchantRules.upgrade(0, 5, state, 3, 5, false, .6, .599999).success());
        assertFalse(EnchantRules.upgrade(0, 5, state, 3, 5, false, .6, .6).success());
        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -1, 1.1})
            assertThrows(IllegalArgumentException.class, () -> EnchantRules.upgrade(0, 5, state, 3, 5, false, invalid, .5));
    }
    @Test void invalidStatesCannotUpgradeOrRepair() {
        var healthy = new EnchantRules.State(0, false, 0);
        assertThrows(IllegalArgumentException.class, () -> EnchantRules.upgrade(5, 5, healthy, 3, 5, false, 1, .5));
        assertThrows(IllegalArgumentException.class, () -> EnchantRules.repair(0, healthy, 3, 1, .5));
        assertThrows(IllegalArgumentException.class, () -> new EnchantRules.State(-1, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new EnchantRules.State(1, false, 2));
    }
}
