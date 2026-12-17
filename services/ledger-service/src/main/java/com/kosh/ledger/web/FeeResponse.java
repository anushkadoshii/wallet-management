package com.kosh.ledger.web;

import java.util.UUID;

public record FeeResponse(UUID merchantId, int rateBps) {
    
}
