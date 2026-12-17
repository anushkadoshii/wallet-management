package com.kosh.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Day 20: plain unit tests. No Spring, no database: FeeCalculator is just arithmetic. */
class FeeCalculatorTest {

    @ParameterizedTest(name = "{0} paise at {1} bps -> fee {2}")
    @CsvSource({
            // amount, rateBps, expected fee   (all in paise)
            "12000, 200, 240",        // the design doc's example: ₹120 at 2% = ₹2.40
            "100,   199, 2",          // ₹1 at 1.99% = 1.99 paise -> 2
            "49,    100, 0",          // 0.49 -> 0  (below half rounds down)
            "50,    100, 1",          // 0.50 -> 1  (exactly half rounds UP)
            "150,   100, 2",          // 1.5  -> 2
            "250,   100, 3",          // 2.5  -> 3  (half UP, not banker's rounding, which would give 2)
            "1,     4999, 0",         // 0.4999 -> 0
            "1,     5000, 1",         // 0.5    -> 1
            "0,     199, 0",          // nothing to charge on
            "12345, 0,   0",          // 0% fee
            "12345, 10000, 12345",    // 100% fee = the whole amount
            "900000000000000, 199, 17910000000000"   // ₹9 lakh crore: still exact, no overflow
    })
    void roundsHalfUpToThePaisa(long amount, int rateBps, long expectedFee) {
        assertThat(FeeCalculator.fee(amount, rateBps)).isEqualTo(expectedFee);
    }

    /** Check against BigDecimal (slow but exact) for every amount from 0 to 20,000 paise at a few rates. */
    @Test
    void agreesWithBigDecimalForManyAmounts() {
        int[] rates = {1, 50, 199, 250, 999, 1234, 5000, 9999, 10000};
        for (int rate : rates) {
            for (long amount = 0; amount <= 20_000; amount++) {
                long expected = BigDecimal.valueOf(amount)
                        .multiply(BigDecimal.valueOf(rate))
                        .divide(BigDecimal.valueOf(10_000), 0, RoundingMode.HALF_UP)
                        .longValueExact();
                long fee = FeeCalculator.fee(amount, rate);
                assertThat(fee).as("amount %d at %d bps", amount, rate).isEqualTo(expected);
                assertThat(fee).isBetween(0L, amount);   // a fee is never negative and never more than the payment
            }
        }
    }

    @Test
    void rejectsBadInput() {
        assertThatThrownBy(() -> FeeCalculator.fee(-1, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeeCalculator.fee(100, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FeeCalculator.fee(100, 10_001)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void overflowThrowsInsteadOfWrappingAround() {
        // Long.MAX_VALUE * 2 doesn't fit in a long. Plain * would silently wrap to a negative number.
        assertThatThrownBy(() -> FeeCalculator.fee(Long.MAX_VALUE, 2)).isInstanceOf(ArithmeticException.class);
    }
}
