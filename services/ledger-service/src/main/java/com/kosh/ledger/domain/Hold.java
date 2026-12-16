package com.kosh.ledger.domain;

import java.time.Instant;
import java.util.UUID;

import com.kosh.ledger.service.HoldNotActiveException;
import com.kosh.ledger.service.InvalidEntryException;

import jakarta.persistence.*;

@Entity 
@Table(name = "hold")
public class Hold {
    
    @Id 
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    private String paymentId;
    private UUID accountId;
    private UUID merchantAccountId;
    private long amount;
    private long capturedAmount;

    @Enumerated(EnumType.STRING)
    private HoldStatus status;

    private UUID captureEntryId;
    private Instant expiresAt;
    private Instant createdAt;
    private Instant updatedAt;

    protected Hold() {}

    public Hold(String paymentId, UUID accountId, UUID merchantAccountId, long amount, Instant expiresAt) {
        this.paymentId = paymentId;
        this.accountId = accountId;
        this.merchantAccountId = merchantAccountId;
        this.amount = amount;
        this.status = HoldStatus.ACTIVE;
        this.expiresAt = expiresAt;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    /** Throws if this hold can't be captured for `amount` at time `now`. Changes nothing. */
    public void checkCapturable(long amount, Instant now) {
        requireActive();
        if (!now.isBefore(expiresAt)) {
            throw new HoldNotActiveException(id, "it expired at " + expiresAt);   // still ACTIVE in the DB, but its time is up
        }
        if (amount < 1 || amount > this.amount) {
            throw new InvalidEntryException("Capture amount must be between 1 and " + this.amount + ", got " + amount);
        }
    }

    public void markCaptured(long amount, UUID entryId) {
        requireActive();
        this.status = HoldStatus.CAPTURED;
        this.capturedAmount = amount;
        this.captureEntryId = entryId;
        this.updatedAt = Instant.now();
    }

    public void markVoided() {
        requireActive();
        this.status = HoldStatus.VOIDED;
        this.updatedAt = Instant.now();
    }

    public void markExpired() {
        requireActive();
        this.status = HoldStatus.EXPIRED;
        this.updatedAt = Instant.now();
    }

    // Only ACTIVE holds may change. Throwing (not silently skipping) stops the caller from releasing held money twice.
    private void requireActive() {
        if (this.status != HoldStatus.ACTIVE) {
            throw new HoldNotActiveException(id, "it is already " + status);
        }
    }

    public UUID getId() {return id;}
    public String getPaymentId() { return paymentId; }
    public UUID getAccountId() { return accountId; }
    public UUID getMerchantAccountId() { return merchantAccountId; }
    public long getAmount() { return amount; }
    public long getCapturedAmount() { return capturedAmount; }
    public HoldStatus getStatus() { return status; }
    public UUID getCaptureEntryId() { return captureEntryId; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

}
