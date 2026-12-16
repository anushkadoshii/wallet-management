package com.kosh.ledger.service;

import java.util.UUID;

/** The hold is already captured, voided or expired (or its time is up). Mapped to 409. */
public class HoldNotActiveException extends RuntimeException {

    private final UUID holdId;

    public HoldNotActiveException(UUID holdId, String reason) {
        super("Hold " + holdId + " cannot be changed: " + reason);
        this.holdId = holdId;
    }

    public UUID getHoldId() { return holdId; }
}
