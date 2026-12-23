package com.kosh.mcp.ledger.dto;

import java.util.UUID;

public record PostingView(UUID accountId, long amount) {
}
