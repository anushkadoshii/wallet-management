package com.kosh.mcp.ledger.dto;

import java.time.Instant;
import java.util.UUID;

public record StatementLineView(
    UUID postingId,
    UUID entryId,
    String entryType,
    long amount,
    Instant postedAt,
    String description) {
}
