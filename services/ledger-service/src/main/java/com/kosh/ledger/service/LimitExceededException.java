package com.kosh.ledger.service;

import java.util.UUID;

public class LimitExceededException extends RuntimeException {
    
    private final UUID accountId;
    private final String limitName;
    private final long limit;

    public LimitExceededException(UUID accountId, String limitName, long limit, String detail) {
        super("Account " + accountId.toString() + " would exceed its " + limitName + " of " + limit + ": " + detail);
        this.accountId = accountId;
        this.limitName = limitName;
        this.limit = limit;
    }

    public UUID getAccountId() { return accountId; }
    public String getLimitName() { return limitName; }
    public long getLimit() { return limit; }
}
