package com.kosh.ledger.web;

import java.util.UUID;

import com.kosh.ledger.domain.WalletLimit;

public record LimitResponse(UUID walletId, Long maxBalance, Long dailyOutLimit, Long maxSinglePayment, long usedToday) {
    
    public static LimitResponse from(WalletLimit limit, long usedToday) {
        return new LimitResponse(limit.getAccountId(), limit.getMaxBalance(), limit.getDailyOutLimit(), limit.getMaxSinglePayment(), usedToday);
    }
}
