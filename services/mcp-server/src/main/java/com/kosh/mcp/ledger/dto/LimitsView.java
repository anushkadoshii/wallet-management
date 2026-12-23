package com.kosh.mcp.ledger.dto;

import java.util.UUID;

public record LimitsView(UUID walletId, Long maxBalance, Long dailyOutLimit, Long maxSinglePayment, long usedToday) {
}
