package com.kosh.mcp.ledger.dto;

import java.time.Instant;
import java.util.UUID;

public record BalanceAsOfView(UUID accountId, Instant at, long posted) {
}
