package com.kosh.ledger.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity 
@Table(name = "wallet_limit")
public class WalletLimit {

    @Id 
    private UUID accountId;
    private Long maxBalance;
    private Long dailyOutLimit;
    private Long maxSinglePayment;
    private Instant updatedAt;

    protected WalletLimit() {}

    public WalletLimit(UUID accountId, Long maxBalance, Long dailyOutLimit, Long maxSinglePayment) {
        this.accountId = accountId;
        this.maxBalance = maxBalance;
        this.dailyOutLimit = dailyOutLimit;
        this.maxSinglePayment = maxSinglePayment;
        this.updatedAt = Instant.now();
    }

    public UUID getAccountId() {return accountId;}
    public Long getMaxBalance() {return maxBalance;}
    public Long getDailyOutLimit() {return dailyOutLimit;}
    public Long getMaxSinglePayment() {return maxSinglePayment;}
    public Instant getUpdatedAt() {return updatedAt;}
}
