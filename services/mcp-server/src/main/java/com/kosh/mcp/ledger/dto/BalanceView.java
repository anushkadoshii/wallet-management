package com.kosh.mcp.ledger.dto;

import java.util.UUID;

public record BalanceView(UUID accountId, long posted, long held, long available) {
}
