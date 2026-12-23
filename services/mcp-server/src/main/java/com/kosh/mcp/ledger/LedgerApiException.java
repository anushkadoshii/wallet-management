package com.kosh.mcp.ledger;

/** Thrown when ledger-service answers 4xx. The message is what the model will read, so keep it clean. */
public class LedgerApiException extends RuntimeException {

    private final int status;

    public LedgerApiException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
