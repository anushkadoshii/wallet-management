package com.kosh.ledger.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.kosh.ledger.config.LedgerProperties;
import com.kosh.ledger.domain.Account;
import com.kosh.ledger.domain.AccountStatus;
import com.kosh.ledger.domain.AccountType;
import com.kosh.ledger.domain.EntryType;
import com.kosh.ledger.domain.Hold;
import com.kosh.ledger.repository.AccountRepository;
import com.kosh.ledger.repository.BalanceRepository;
import com.kosh.ledger.repository.HoldRepository;

@Service 
public class HoldService {
    static final int EXPIRY_BATCH = 100;

    private final HoldRepository holds;
    private final BalanceRepository balances;
    private final AccountRepository accounts;

    private final LedgerService ledgerService;
    private final TransactionRunner transactionRunner;
    private final LedgerProperties ledgerProperties;

    private final FeeService fees;
    private final LimitService limits;

    // Constructor injection: Spring sees this constructor and passes in all six beans.
    public HoldService(HoldRepository holds,
                       BalanceRepository balances,
                       AccountRepository accounts,
                       LedgerService ledgerService,
                       TransactionRunner transactionRunner,
                       LedgerProperties ledgerProperties,
                       FeeService fees,
                       LimitService limits) {
        this.holds = holds;
        this.balances = balances;
        this.accounts = accounts;
        this.ledgerService = ledgerService;
        this.transactionRunner = transactionRunner;
        this.ledgerProperties = ledgerProperties;
        this.fees = fees;
        this.limits = limits;
    }

    public Hold placeHold(String paymentId, UUID walletId, UUID merchantId, long amount) {
        // null check FIRST: || stops at the first true, so isBlank() never runs on null.
        if (paymentId == null || paymentId.isBlank() || walletId == null || merchantId == null || amount <= 0) {
            throw new InvalidEntryException("paymentId, walletId, merchantId and a positive amount are required");
        }
        return transactionRunner.inTransaction(() -> {
            Optional<Hold> existing = holds.findByPaymentId(paymentId);
            if (existing.isPresent()) {
                Hold h = existing.get();
                if (h.getAccountId().equals(walletId) && h.getMerchantAccountId().equals(merchantId) && h.getAmount() == amount) {
                    return h;
                }
                throw new InvalidEntryException("Payment Id " + paymentId + " was already used for a different hold");
            }
            
            Account wallet = accounts.findById(walletId).orElseThrow(() -> new AccountNotFoundException(walletId));
            if (wallet.getType() != AccountType.CUSTOMER_WALLET) {
                throw new InvalidEntryException("Holds can only be placed on Customer Wallet.");
            }
            if (wallet.getStatus() != AccountStatus.ACTIVE) {
                throw new AccountNotActiveException(walletId, wallet.getStatus());
            }

            Account merchant = accounts.findById(merchantId).orElseThrow(() -> new AccountNotFoundException(merchantId));
            if (merchant.getType() != AccountType.MERCHANT) {
                throw new InvalidEntryException("Holds can only be placed for a Merchant");
            }
            if (merchant.getStatus() == AccountStatus.CLOSED) {
                throw new AccountNotActiveException(merchantId, AccountStatus.CLOSED);
            }

            limits.checkHold(walletId, amount);
            
            if (balances.placeHold(walletId, amount) == 0) {
                throw new InsufficientFundsException(walletId, amount);
            }

            Instant expiresAt = Instant.now().plus(ledgerProperties.holdTtl());
            return holds.save(new Hold(paymentId, walletId, merchantId, amount, expiresAt));
        });
    }

    public UUID captureHold(UUID holdId, long amount) {
        return transactionRunner.inTransaction(() -> {
            // 1. Lock the hold row so void/expiry can't touch it until we commit.
            Hold hold = holds.findByIdForUpdate(holdId).orElseThrow(() -> new HoldNotFoundException(holdId));
            hold.checkCapturable(amount, Instant.now());

            // 2. Release first, or the debit below would see the money as still held and fail.
            release(hold.getAccountId(), hold.getAmount());

            // 3. The real money movement: wallet -amount, merchant +(amount - fee), FEE_REVENUE +fee
            long fee = fees.feeFor(hold.getMerchantAccountId(), amount);
            UUID feeRevenue = accounts.findByType(AccountType.FEE_REVENUE)
                    .orElseThrow(() -> new IllegalStateException("FEE_REVENUE account missing")).getId();
            List<EntryRequest.Line> lines = new ArrayList<>();
            lines.add(new EntryRequest.Line(hold.getAccountId(), -amount));
            if (amount - fee != 0) {                                   // zero lines are rejected by validate()
                lines.add(new EntryRequest.Line(hold.getMerchantAccountId(), amount - fee));
            }
            if (fee != 0) {
                lines.add(new EntryRequest.Line(feeRevenue, fee));
            }
            EntryRequest req = new EntryRequest(
                "capture:" + holdId,
                EntryType.PAYMENT_CAPTURE,
                "HOLD",
                holdId.toString(),
                null,
                "api",
                null,
                lines);
            UUID entryId = ledgerService.post(req); // joins THIS transaction (TransactionRunner sees one is open)

            // 4. Mark it. The balance queries cleared JPA's memory, so `hold` is detached: save() merges it back.
            hold.markCaptured(amount, entryId);
            holds.save(hold);
            return entryId;
        });
    }

    /** Cancel before capture: give the held money back. No journal entry. */
    public void voidHold(UUID holdId) {
        transactionRunner.inTransaction(() -> {
            Hold hold = holds.findByIdForUpdate(holdId).orElseThrow(() -> new HoldNotFoundException(holdId));
            hold.markVoided();
            release(hold.getAccountId(), hold.getAmount());
            holds.save(hold);
            return null;
        });
    }

    /** Expires up to EXPIRY_BATCH holds that are past expires_at; returns how many. */
    public int expireDue(Instant now) {
        return transactionRunner.inTransaction(() -> {
            List<Hold> due = holds.lockExpired(now, EXPIRY_BATCH); // FOR UPDATE SKIP LOCKED

            // Add up per wallet. TreeMap = sorted by wallet id, so every replica locks balances in the same order.
            Map<UUID, Long> releaseByWallet = new TreeMap<>();
            for (Hold h: due) {
                h.markExpired();
                releaseByWallet.merge(h.getAccountId(), h.getAmount(), Long::sum);
            }
            for (Map.Entry<UUID, Long> e: releaseByWallet.entrySet()) {
                release(e.getKey(), e.getValue());
            }
            holds.saveAll(due);
            return due.size();
        });
    }

    private void release(UUID walletId, long amount) {
        if (balances.releaseHold(walletId, amount) == 0) {
            throw new IllegalStateException("Wallet " + walletId + " has less than " + amount + " held");
        }
    }
}