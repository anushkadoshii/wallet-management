package com.kosh.ledger.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.kosh.ledger.domain.Account;
import com.kosh.ledger.domain.AccountType;
import com.kosh.ledger.domain.FeeCalculator;
import com.kosh.ledger.domain.FeeRule;
import com.kosh.ledger.repository.AccountRepository;
import com.kosh.ledger.repository.FeeRuleRepository;

@Service
public class FeeService {

    private final FeeRuleRepository feeRules;
    private final AccountRepository accounts;

    public FeeService(FeeRuleRepository feeRules, AccountRepository accounts) {
        this.feeRules = feeRules;
        this.accounts = accounts;
    }

    /** The merchant's rate in basis points; 0 when no rule was set. */
    public int rateFor(UUID merchantId) {
        Optional<FeeRule> rule = feeRules.findById(merchantId);
        if (rule.isPresent()) {
            return rule.get().getRateBps();
        } else return 0;
    }

    /** The fee (paise) this merchant pays on a payment of `amount` paise. */
    public long feeFor(UUID merchantId, long amount) {
        int rateBps = rateFor(merchantId);
        return FeeCalculator.fee(amount, rateBps);
    }

    /** For GET /fees/{id}: rateFor, but 404 for an unknown id and 422 for a non-merchant. */
    @Transactional(readOnly = true)
    public int getRate(UUID merchantId) {
        requireMerchant(merchantId);
        return rateFor(merchantId);

    }

    @Transactional
    public FeeRule setRate(UUID merchantId, int rateBps) {
        requireMerchant(merchantId);
        if (rateBps < 0 || rateBps > FeeCalculator.BPS_PER_WHOLE) {
            throw new InvalidEntryException("Rate in BPS must be between 0 and 10000");
        }
        FeeRule rule = new FeeRule(merchantId, rateBps);
        feeRules.save(rule);
        return rule;
    }

    private void requireMerchant(UUID merchantId) {
        Account account = accounts.findById(merchantId).orElseThrow(() -> new AccountNotFoundException(merchantId));
        if (account.getType() != AccountType.MERCHANT) {
            throw new InvalidEntryException("Rate is only for Merchant Account type.");
        }
    }
}
