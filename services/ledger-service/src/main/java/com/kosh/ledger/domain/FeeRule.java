package com.kosh.ledger.domain;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity 
@Table(name = "fee_rule")
public class FeeRule {
    
    @Id 
    private UUID merchantAccountId;
    private int rateBps;
    private Instant updatedAt;

    protected FeeRule() {}

    public FeeRule(UUID merchantAccountId, int rateBps) {
        this.merchantAccountId = merchantAccountId;
        this.rateBps = rateBps;
        this.updatedAt = Instant.now();
    }

    public UUID getMerchantAccountId() {return merchantAccountId;}
    public int getRateBps() {return rateBps;}
    public Instant getUpdatedAt() {return updatedAt;}
}
