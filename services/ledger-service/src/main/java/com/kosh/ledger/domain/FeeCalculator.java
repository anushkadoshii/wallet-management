package com.kosh.ledger.domain;

public final class FeeCalculator {
    
    public static final int BPS_PER_WHOLE = 10000;

    private FeeCalculator() {}

    public static long fee(long amount, int rateBps) {
        if (amount < 0) {
            throw new IllegalArgumentException("Amount can not be negative");
        }
        if (rateBps < 0 || rateBps > BPS_PER_WHOLE) {
            throw new IllegalArgumentException("Fee rate must be between 0 and 10000");
        }
        return (Math.multiplyExact(amount, rateBps) + BPS_PER_WHOLE/2)/BPS_PER_WHOLE;
    }
}
