package com.kosh.ledger.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.kosh.ledger.TestcontainersConfiguration;
import com.kosh.ledger.domain.AccountType;
import com.kosh.ledger.domain.Hold;
import com.kosh.ledger.invariant.InvariantChecker;
import com.kosh.ledger.repository.BalanceRepository;
import com.kosh.ledger.service.AccountService;
import com.kosh.ledger.service.HoldNotActiveException;
import com.kosh.ledger.service.HoldService;
import com.kosh.ledger.service.LedgerService;
import com.kosh.ledger.service.TransactionRunner;

/**
 * Day 19: holds under contention. Same harness as the Day 16-17 crowd test.
 * The background expiry job is OFF, so only the test's own threads touch holds.
 */
@SpringBootTest(properties = "kosh.ledger.hold-expiry-job.enabled=false")
@Import(TestcontainersConfiguration.class)
class ConcurrentHoldsTest {

    @Autowired HoldService holds;
    @Autowired LedgerService ledger;
    @Autowired AccountService accountService;
    @Autowired BalanceRepository balances;
    @Autowired TransactionRunner transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired InvariantChecker checker;

    @AfterEach
    void booksStillBalance() {
        assertThat(checker.check()).isEmpty();
    }

    private UUID fundedWallet(long amount) {
        UUID id = accountService.create("crowd-" + UUID.randomUUID(), AccountType.CUSTOMER_WALLET).getId();
        ledger.topUp("crowd-" + UUID.randomUUID(), id, amount);
        return id;
    }

    private UUID merchant() {
        return accountService.create("crowd-shop-" + UUID.randomUUID(), AccountType.MERCHANT).getId();
    }

    /** Placing holds is the same race as Day 16: 1,000 ₹1 holds on ₹100 → exactly 100 fit. */
    @Test
    void exactlyOneHundredOfAThousandHoldsFit() throws InterruptedException {
        UUID wallet = fundedWallet(100);
        UUID shop = merchant();

        ConcurrencyHarness.Outcome outcome = ConcurrencyHarness.run(1000, 50,
                n -> holds.placeHold("crowd-" + UUID.randomUUID(), wallet, shop, 1));

        assertThat(outcome.unexpected()).isEmpty();
        assertThat(outcome.succeeded()).isEqualTo(100);
        assertThat(outcome.insufficientFunds()).isEqualTo(900);
        assertThat(balances.findById(wallet).orElseThrow().getHeld()).isEqualTo(100);
        assertThat(balances.findById(wallet).orElseThrow().getPosted()).isEqualTo(100);   // no money moved
    }

    /** Capture and void fired at the same hold at the same moment: exactly one wins, never both. */
    @Test
    void captureAndVoidRacingOnTheSameHoldExactlyOneWins() throws InterruptedException {
        int holdCount = 50;
        UUID wallet = fundedWallet(holdCount * 2L);
        UUID shop = merchant();
        List<Hold> placed = new ArrayList<>();
        for (int i = 0; i < holdCount; i++) {
            placed.add(holds.placeHold("race-" + UUID.randomUUID(), wallet, shop, 2));
        }

        // task 2k captures hold k, task 2k+1 voids hold k → every hold gets one of each, at once
        ConcurrencyHarness.Outcome outcome = ConcurrencyHarness.run(holdCount * 2, 20, n -> {
            UUID holdId = placed.get(n / 2).getId();
            if (n % 2 == 0) {
                holds.captureHold(holdId, 2);
            } else {
                holds.voidHold(holdId);
            }
        });

        // per hold: one call succeeded, the other got "already CAPTURED/VOIDED"
        assertThat(outcome.succeeded()).isEqualTo(holdCount);
        assertThat(outcome.unexpected()).hasSize(holdCount).allMatch(t -> t instanceof HoldNotActiveException);

        Integer captured = jdbc.queryForObject(
                "SELECT COUNT(*) FROM hold WHERE account_id = ? AND status = 'CAPTURED'", Integer.class, wallet);
        Integer voided = jdbc.queryForObject(
                "SELECT COUNT(*) FROM hold WHERE account_id = ? AND status = 'VOIDED'", Integer.class, wallet);
        assertThat(captured + voided).isEqualTo(holdCount);

        // money matches what actually got captured; nothing is still held
        assertThat(balances.findById(wallet).orElseThrow().getHeld()).isZero();
        assertThat(balances.findById(wallet).orElseThrow().getPosted()).isEqualTo(holdCount * 2L - captured * 2L);
        assertThat(balances.findById(shop).orElseThrow().getPosted()).isEqualTo(captured * 2L);
    }

    /**
     * Several "replicas" run the expiry job at once. SKIP LOCKED gives each a different batch:
     * every hold expires exactly once, and sorted release order means no deadlock (so no retries).
     */
    @Test
    void parallelExpiryRunsExpireEachHoldExactlyOnce() throws InterruptedException {
        while (holds.expireDue(Instant.now()) > 0) { }       // start clean: nothing else is due

        // 4 wallets x 60 holds, created interleaved so every batch mixes wallets
        List<UUID> wallets = List.of(fundedWallet(60), fundedWallet(60), fundedWallet(60), fundedWallet(60));
        UUID shop = merchant();
        for (int i = 0; i < 60; i++) {
            for (UUID w : wallets) {
                holds.placeHold("exp-" + UUID.randomUUID(), w, shop, 1);
            }
        }
        for (UUID w : wallets) {                                  // only OUR holds: other tests' holds stay put
            jdbc.update("UPDATE hold SET expires_at = now() - interval '1 minute' WHERE account_id = ?", w);
        }

        AtomicInteger expired = new AtomicInteger();
        long retriesBefore = transactions.retries();
        ConcurrencyHarness.Outcome outcome = ConcurrencyHarness.run(4, 4, n -> {
            int got;
            while ((got = holds.expireDue(Instant.now())) > 0) {   // each thread = one replica's job loop
                expired.addAndGet(got);
            }
        });

        assertThat(outcome.unexpected()).isEmpty();
        assertThat(expired.get()).isEqualTo(240);                  // not 480: no hold expired twice
        assertThat(transactions.retries() - retriesBefore).isZero();   // no deadlock had to be retried
        for (UUID w : wallets) {
            assertThat(balances.findById(w).orElseThrow().getHeld()).isZero();
        }
        Integer stillActive = jdbc.queryForObject(
                "SELECT COUNT(*) FROM hold WHERE status = 'ACTIVE' AND expires_at <= now()", Integer.class);
        assertThat(stillActive).isZero();
    }
}
