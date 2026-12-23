package com.kosh.mcp.ledger;

/** ledger-service is down, too slow, or answered 5xx. Different from LedgerApiException (the request itself was wrong). */
public class LedgerUnavailableException extends RuntimeException {

    public LedgerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
