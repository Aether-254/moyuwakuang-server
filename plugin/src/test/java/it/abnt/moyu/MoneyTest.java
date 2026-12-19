package it.abnt.moyu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.*;

class MoneyTest {
    @Test void amountsRoundTripWithoutLocaleOrOverflow() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"));
            for (long amount : new long[]{0, 1, 15, 5000, -1, Long.MIN_VALUE, Long.MAX_VALUE})
                assertEquals(amount, Money.parse(Money.format(amount)));
            assertEquals("50.00", Money.format(5000));
        } finally { Locale.setDefault(previous); }
    }

    @Test void deathDropsFloorAtOneCentWithoutMultiplicationOverflow() {
        assertEquals(150, Money.percentFloor(1000, 15));
        assertEquals(0, Money.percentFloor(6, 15));
        assertEquals(1, Money.percentFloor(7, 15));
        assertEquals(Long.MAX_VALUE, Money.percentFloor(Long.MAX_VALUE, 100));
        assertThrows(IllegalArgumentException.class, () -> Money.percentFloor(100, 101));
        assertThrows(IllegalArgumentException.class, () -> Money.percentFloor(-1, 15));
    }

    @ParameterizedTest @ValueSource(strings = {"1.001", "NaN", "1e2", "1,00", "+1", "01", ""})
    void malformedAmountsAreRejected(String value) {
        assertThrows(IllegalArgumentException.class, () -> Money.parse(value));
    }
}
