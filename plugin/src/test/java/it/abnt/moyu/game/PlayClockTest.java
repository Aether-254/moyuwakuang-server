package it.abnt.moyu.game;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlayClockTest {
    @Test void disconnectSavesTheExactRemainderAndOfflineTimeIsFree() {
        PlayClock before = new PlayClock(1_800_000, 1000);
        long saved = before.advance(61_123);
        assertEquals(1_739_877, saved);
        PlayClock rejoined = new PlayClock(saved, 86_400_000);
        assertEquals(saved, rejoined.remainingMs());
        assertEquals(saved - 500, rejoined.advance(86_400_500));
    }

    @Test void repeatedTicksAndEarlierReadingsCannotMintTime() {
        PlayClock clock = new PlayClock(1000, 1000);
        assertEquals(500, clock.advance(1500));
        assertEquals(500, clock.advance(1500));
        assertEquals(500, clock.advance(1200));
        assertEquals(0, clock.advance(10000));
        assertEquals(0, clock.advance(20000));
    }
}
