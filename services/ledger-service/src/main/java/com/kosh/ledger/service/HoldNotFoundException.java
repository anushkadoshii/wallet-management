package com.kosh.ledger.service;

import java.util.UUID;

/** No hold with this id. Mapped to 404. */
public class HoldNotFoundException extends RuntimeException {

    private final UUID holdId;

    public HoldNotFoundException(UUID holdId) {
        super("Hold " + holdId + " not found");
        this.holdId = holdId;
    }

    public UUID getHoldId() { return holdId; }
}
