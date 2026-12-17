package com.kosh.ledger.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import com.kosh.ledger.TestcontainersConfiguration;
import com.kosh.ledger.domain.AccountType;
import com.kosh.ledger.invariant.InvariantChecker;
import com.kosh.ledger.repository.BalanceRepository;
import com.kosh.ledger.service.AccountService;
import com.kosh.ledger.service.LedgerService;
import com.kosh.ledger.service.LimitExceededException;
import com.kosh.ledger.service.LimitService;

/**
 * Day 20: limits under a crowd. A limit checked with "read, then decide, then write" would let
 * many threads through at once. These prove ours can't be overshot by even 1 paisa.
 */
@SpringBootTest(properties = "kosh.ledger.hold-expiry-job.enabled=false")
@Import(TestcontainersConfiguration.class)
class ConcurrentLimitsTest {

    @Autowired LedgerService ledger;
    @Autowired LimitService limits;
    @Autowired AccountService accountService;
    @Autowired BalanceRepository balances;
    @Autowired InvariantChecker checker;

    @AfterEach
    void booksStillBalance() {
        assertThat(checker.check()).isEmpty();
    }

    private UUID wallet(long amount) {
        UUID id = accountService.create("crowd-" + UUID.randomUUID(), AccountType.CUSTOMER_WALLET).getId();
        if (amount > 0) {
            ledger.topUp("crowd-" + UUID.randomUUID(), id, amount);
        }
        return id;
    }

    private long posted(UUID id) {
        return balances.findById(id).orElseThrow().getPosted();
    }

    /** ₹10 in the wallet but a ₹1 daily limit: 1,000 one-paisa transfers -> exactly 100 get out. */
    @Test
    void theDailyLimitIsNeverOvershot() throws InterruptedException {
        UUID asha = wallet(1_000);
        UUID ravi = wallet(0);
        limits.set(asha, null, 100L, null);

        ConcurrencyHarness.Outcome outcome = ConcurrencyHarness.run(1_000, 50,
                n -> ledger.transfer("crowd-" + UUID.randomUUID(), asha, ravi, 1));

        assertThat(outcome.succeeded()).isEqualTo(100);
        assertThat(outcome.unexpected()).hasSize(900).allMatch(t -> t instanceof LimitExceededException);
        assertThat(limits.outflowToday(asha)).isEqualTo(100);
        assertThat(posted(asha)).isEqualTo(900);
        assertThat(posted(ravi)).isEqualTo(100);
    }

    /** A max balance of 100: 500 one-paisa top-ups at once -> exactly 100 land. */
    @Test
    void theMaxBalanceIsNeverOvershot() throws InterruptedException {
        UUID asha = wallet(0);
        limits.set(asha, 100L, null, null);

        ConcurrencyHarness.Outcome outcome = ConcurrencyHarness.run(500, 50,
                n -> ledger.topUp("crowd-" + UUID.randomUUID(), asha, 1));

        assertThat(outcome.succeeded()).isEqualTo(100);
        assertThat(outcome.unexpected()).hasSize(400).allMatch(t -> t instanceof LimitExceededException);
        assertThat(posted(asha)).isEqualTo(100);
    }
}
