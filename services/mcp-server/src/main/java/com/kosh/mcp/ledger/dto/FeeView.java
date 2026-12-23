package com.kosh.mcp.ledger.dto;

import java.util.UUID;

public record FeeView(UUID merchantId, int rateBps) {
}
