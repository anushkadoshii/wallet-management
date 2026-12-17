package com.kosh.ledger.service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kosh.ledger.domain.Account;
import com.kosh.ledger.domain.AccountType;
import com.kosh.ledger.domain.WalletLimit;
import com.kosh.ledger.repository.AccountRepository;
import com.kosh.ledger.repository.BalanceRepository;
import com.kosh.ledger.repository.WalletLimitRepository;

@Service
public class LimitService {

    /** "Today" means today in India: the daily limit resets at IST midnight, not UTC midnight. */
    static final ZoneId DAY_ZONE = ZoneId.of("Asia/Kolkata");

    private final WalletLimitRepository limits;
    private final AccountRepository accounts;
    private final BalanceRepository balances;

    public LimitService(WalletLimitRepository limits, AccountRepository accounts, BalanceRepository balances) {
        this.limits = limits;
        this.accounts = accounts;
        this.balances = balances;
    }

    public static LocalDate today() {
        return LocalDate.now(DAY_ZONE);
    }

    /** For GET /limits/{id}. A wallet with no row gets a WalletLimit with all three limits null. */
    @Transactional(readOnly = true)
    public WalletLimit get(UUID walletId) {
        requireWallet(walletId);
        Optional<WalletLimit> walletLimit = limits.findById(walletId);
        if (walletLimit.isPresent()) {
            return walletLimit.get();
        } else return new WalletLimit(walletId, null, null, null);
    }

    public long outflowToday(UUID walletId) {
        return limits.outflowOn(walletId, today()).orElse(0L);
    }

    /** PUT semantics: replaces all three limits. null = that limit is off. */
    @Transactional
    public WalletLimit set(UUID walletId, Long maxBalance, Long dailyOutLimit, Long maxSinglePayment) {
        requireWallet(walletId);
        if (maxBalance != null && maxBalance <= 0) {
            throw new InvalidEntryException("maxBalance cannot be <= 0");
        }
        if (dailyOutLimit != null && dailyOutLimit <= 0) {
            throw new InvalidEntryException("dailyOutLimit cannot be <= 0");
        }
        if (maxSinglePayment != null && maxSinglePayment <= 0) {
            throw new InvalidEntryException("maxSinglePayment cannot be <= 0");
        }
        WalletLimit walletLimit = new WalletLimit(walletId, maxBalance, dailyOutLimit, maxSinglePayment);
        limits.save(walletLimit);
        return walletLimit;
    }

    /** Before a hold: would this amount fit? Records nothing; capture is when the money leaves. (Q7) */
    public void checkHold(UUID walletId, long amount) {
        Optional<WalletLimit> limit = limits.findById(walletId);
        if (limit.isEmpty()) return;
        checkSingle(walletId, limit.get(), amount);
        long used = outflowToday(walletId);
        if (limit.get().getDailyOutLimit() != null && used + amount > limit.get().getDailyOutLimit()) {
            throw new LimitExceededException(walletId, "Daily Out Limit", limit.get().getDailyOutLimit(), "already sent " + used + " today, tried " + amount);
        }
    }

    /**
     * Called by LedgerService INSIDE the posting transaction, AFTER the balance rows were updated.
     * Throwing here rolls the whole entry back.
     */
    public void enforce(Map<UUID, Long> netByAccount, Map<UUID, Account> accountsById) {
        for (Map.Entry<UUID, Long> e: netByAccount.entrySet()) {
            UUID id = e.getKey();
            long net = e.getValue();
            if (accountsById.get(id).getType() != AccountType.CUSTOMER_WALLET) {
                continue;
            }
            WalletLimit walletLimit = limits.findById(id).orElse(null);
            if (net < 0) {
                recordOutflow(id, -net, walletLimit);
            } else if (net > 0 && walletLimit != null && walletLimit.getMaxBalance() != null) {
                long posted = balances.findById(id).orElseThrow().getPosted();
                if (posted > walletLimit.getMaxBalance()) {
                    throw new LimitExceededException(id, "maximum balance", walletLimit.getMaxBalance(), "balance would be " + posted);
                }
            }
        }

    }

    private void recordOutflow(UUID walletId, long amount, WalletLimit limit) {
        long dailyLimit = Long.MAX_VALUE;   // no daily limit: still count it, so a limit set later today sees the truth
        if (limit != null) {
            checkSingle(walletId, limit, amount);          // always, whenever there's a limit row
            if (limit.getDailyOutLimit() != null) {
                dailyLimit = limit.getDailyOutLimit();
            }
        }
        if (amount > dailyLimit || limits.addOutflow(walletId, today(), amount, dailyLimit)==0) {
            throw new LimitExceededException(walletId, "Daily Out Limit", dailyLimit, "tried to send " + amount + " more today");
        }
    }

    private void checkSingle(UUID walletId, WalletLimit limit, long amount) {
        if (limit.getMaxSinglePayment() != null && amount > limit.getMaxSinglePayment()) {
            throw new LimitExceededException(walletId, "Max Single Payment", limit.getMaxSinglePayment(), "tried " + amount);
        }
    }

    private void requireWallet(UUID walletId) {
        Account account = accounts.findById(walletId).orElseThrow(() -> new AccountNotFoundException(walletId));
        if (account.getType() != AccountType.CUSTOMER_WALLET) {
            throw new InvalidEntryException("must be Customer Wallet");
        }
    }
}
