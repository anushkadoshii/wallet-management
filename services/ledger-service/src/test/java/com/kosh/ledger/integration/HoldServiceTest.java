package com.kosh.ledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.kosh.ledger.TestcontainersConfiguration;
import com.kosh.ledger.domain.AccountStatus;
import com.kosh.ledger.domain.AccountType;
import com.kosh.ledger.domain.Balance;
import com.kosh.ledger.domain.EntryType;
import com.kosh.ledger.domain.Hold;
import com.kosh.ledger.domain.HoldStatus;
import com.kosh.ledger.domain.JournalEntry;
import com.kosh.ledger.domain.Posting;
import com.kosh.ledger.invariant.InvariantChecker;
import com.kosh.ledger.repository.BalanceRepository;
import com.kosh.ledger.repository.HoldRepository;
import com.kosh.ledger.repository.JournalEntryRepository;
import com.kosh.ledger.service.AccountNotActiveException;
import com.kosh.ledger.service.AccountService;
import com.kosh.ledger.service.HoldExpiryJob;
import com.kosh.ledger.service.HoldNotActiveException;
import com.kosh.ledger.service.HoldNotFoundException;
import com.kosh.ledger.service.HoldService;
import com.kosh.ledger.service.InsufficientFundsException;
import com.kosh.ledger.service.InvalidEntryException;
import com.kosh.ledger.service.LedgerService;

/**
 * Day 19: place, capture (full and partial), void and expire holds against a real Postgres.
 * The background expiry job is switched OFF here, so each test decides when expiry runs.
 * NOT @Transactional: everything commits for real, like LedgerIntegrationTest.
 */
@SpringBootTest(properties = "kosh.ledger.hold-expiry-job.enabled=false")
@Import(TestcontainersConfiguration.class)
class HoldServiceTest {

    @Autowired HoldService holds;
    @Autowired HoldRepository holdRepository;
    @Autowired LedgerService ledger;
    @Autowired AccountService accountService;
    @Autowired BalanceRepository balances;
    @Autowired JournalEntryRepository entries;
    @Autowired JdbcTemplate jdbc;
    @Autowired InvariantChecker checker;

    /** After every test: books balance AND held = sum of active holds, for every account. */
    @AfterEach
    void booksStillBalance() {
        assertThat(checker.check()).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

    private UUID fundedWallet(long amount) {
        UUID id = accountService.create("hold-" + UUID.randomUUID(), AccountType.CUSTOMER_WALLET).getId();
        if (amount > 0) {
            ledger.topUp("hold-" + UUID.randomUUID(), id, amount);
        }
        return id;
    }

    private UUID merchant() {
        return accountService.create("shop-" + UUID.randomUUID(), AccountType.MERCHANT).getId();
    }

    private Hold place(UUID wallet, UUID merchant, long amount) {
        return holds.placeHold("pay-" + UUID.randomUUID(), wallet, merchant, amount);
    }

    private Balance balance(UUID accountId) {
        return balances.findById(accountId).orElseThrow();
    }

    private Hold reload(UUID holdId) {
        return holdRepository.findById(holdId).orElseThrow();
    }

    private long postingCount(UUID accountId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM posting WHERE account_id = ?", Long.class, accountId);
    }

    /** Pretend the hold's 30 minutes are already up (the hold table is not append-only). */
    private void makeDue(UUID holdId) {
        jdbc.update("UPDATE hold SET expires_at = now() - interval '1 minute' WHERE id = ?", holdId);
    }

    /** What the job does: keep expiring batches until nothing is due. */
    private int expireAllDue() {
        int total = 0;
        int n;
        while ((n = holds.expireDue(Instant.now())) > 0) {
            total += n;
        }
        return total;
    }

    // ---------------------------------------------------------------- placing a hold

    @Test
    void placingAHoldRaisesHeldButMovesNoMoney() {
        UUID wallet = fundedWallet(100);
        UUID shop = merchant();
        Instant before = Instant.now();

        Hold hold = place(wallet, shop, 80);

        Balance b = balance(wallet);
        assertThat(b.getPosted()).isEqualTo(100);       // still her money
        assertThat(b.getHeld()).isEqualTo(80);          // but reserved
        assertThat(b.getAvailable()).isEqualTo(20);     // so only 20 is spendable
        assertThat(postingCount(wallet)).isEqualTo(1);  // only the top-up: a hold is NOT a journal entry
        assertThat(postingCount(shop)).isZero();

        assertThat(hold.getStatus()).isEqualTo(HoldStatus.ACTIVE);
        assertThat(hold.getCapturedAmount()).isZero();
        assertThat(hold.getExpiresAt())                 // now + 30 minutes (from kosh.ledger.hold-ttl)
                .isBetween(before.plus(Duration.ofMinutes(29)), Instant.now().plus(Duration.ofMinutes(31)));
    }

    @Test
    void aHoldLargerThanWhatIsAvailableIsRejected() {
        UUID wallet = fundedWallet(100);
        UUID shop = merchant();
        place(wallet, shop, 80);                        // available is now 20

        String paymentId = "pay-" + UUID.randomUUID();
        assertThatThrownBy(() -> holds.placeHold(paymentId, wallet, shop, 30))
                .isInstanceOf(InsufficientFundsException.class);

        assertThat(balance(wallet).getHeld()).isEqualTo(80);                  // unchanged
        assertThat(holdRepository.findByPaymentId(paymentId)).isEmpty();      // rolled back: no hold row
    }

    @Test
    void heldMoneyCannotBeSpentByATransfer() {
        UUID wallet = fundedWallet(100);
        UUID friend = fundedWallet(0);
        place(wallet, merchant(), 80);

        // The OLD debit code already checks posted - held, so holds are respected for free.
        assertThatThrownBy(() -> ledger.transfer("t-" + UUID.randomUUID(), wallet, friend, 30))
                .isInstanceOf(InsufficientFundsException.class);
        ledger.transfer("t-" + UUID.randomUUID(), wallet, friend, 20);      // exactly what's available

        assertThat(balance(wallet).getPosted()).isEqualTo(80);
        assertThat(balance(wallet).getHeld()).isEqualTo(80);
        assertThat(balance(wallet).getAvailable()).isZero();
    }

    @Test
    void theSamePaymentIdTwiceReturnsTheSameHold() {
        UUID wallet = fundedWallet(100);
        UUID shop = merchant();
        String paymentId = "pay-" + UUID.randomUUID();

        Hold first = holds.placeHold(paymentId, wallet, shop, 80);
        Hold again = holds.placeHold(paymentId, wallet, shop, 80);           // a retry

        assertThat(again.getId()).isEqualTo(first.getId());
        assertThat(balance(wallet).getHeld()).isEqualTo(80);                 // held once, not 160

        // Same paymentId, different amount: a mistake, not a retry.
        assertThatThrownBy(() -> holds.placeHold(paymentId, wallet, shop, 50))
                .isInstanceOf(InvalidEntryException.class);
    }

    @Test
    void holdsNeedAnActiveCustomerWalletAndAMerchant() {
        UUID wallet = fundedWallet(100);
        UUID otherWallet = fundedWallet(100);
        UUID shop = merchant();

        // merchant must be a MERCHANT, wallet must be a CUSTOMER_WALLET
        assertThatThrownBy(() -> place(wallet, otherWallet, 10)).isInstanceOf(InvalidEntryException.class);
        assertThatThrownBy(() -> place(shop, shop, 10)).isInstanceOf(InvalidEntryException.class);

        // a frozen wallet can't authorize new payments
        accountService.updateStatus(wallet, AccountStatus.FROZEN);
        assertThatThrownBy(() -> place(wallet, shop, 10)).isInstanceOf(AccountNotActiveException.class);

        // bad input is rejected before touching the database
        assertThatThrownBy(() -> place(otherWallet, shop, 0)).isInstanceOf(InvalidEntryException.class);
        assertThatThrownBy(() -> holds.placeHold(null, otherWallet, shop, 10)).isInstanceOf(InvalidEntryException.class);

        assertThat(balance(wallet).getHeld()).isZero();
        assertThat(balance(otherWallet).getHeld()).isZero();
    }

    // ---------------------------------------------------------------- capture

    @Test
    void fullCaptureMovesTheMoneyAndReleasesTheHold() {
        UUID wallet = fundedWallet(100);
        UUID shop = merchant();
        Hold hold = place(wallet, shop, 80);

        UUID entryId = holds.captureHold(hold.getId(), 80);

        assertThat(balance(wallet).getPosted()).isEqualTo(20);
        assertThat(balance(wallet).getHeld()).isZero();
        assertThat(balance(shop).getPosted()).isEqualTo(80);

        Hold captured = reload(hold.getId());
        assertThat(captured.getStatus()).isEqualTo(HoldStatus.CAPTURED);
        assertThat(captured.getCapturedAmount()).isEqualTo(80);
        assertThat(captured.getCaptureEntryId()).isEqualTo(entryId);       // hold → entry link

        JournalEntry entry = entries.findWithPostingsById(entryId).orElseThrow();
        assertThat(entry.getType()).isEqualTo(EntryType.PAYMENT_CAPTURE);
        assertThat(entry.getRequestId()).isEqualTo("capture:" + hold.getId());
        assertThat(entry.getReferenceType()).isEqualTo("HOLD");
        assertThat(entry.getReferenceId()).isEqualTo(hold.getId().toString());
        assertThat(entry.getPostings()).extracting(Posting::getAccountId, Posting::getAmount)
                .containsExactlyInAnyOrder(
                        tuple(wallet, -80L),
                        tuple(shop, 80L));
    }

    @Test
    void partialCaptureTakesPartAndReleasesTheWholeHold() {
        UUID wallet = fundedWallet(100);
        UUID shop = merchant();
        Hold hold = place(wallet, shop, 80);

        holds.captureHold(hold.getId(), 50);

        Balance b = balance(wallet);
        assertThat(b.getPosted()).isEqualTo(50);        // 50 left her wallet
        assertThat(b.getHeld()).isZero();               // the WHOLE 80 was released, not just 50
        assertThat(b.getAvailable()).isEqualTo(50);     // so the unused 30 is spendable again
        assertThat(balance(shop).getPosted()).isEqualTo(50);
        assertThat(reload(hold.getId()).getCapturedAmount()).isEqualTo(50);
    }

    @Test
    void captureMustBeBetweenOneAndTheHoldAmount() {
        UUID wallet = fundedWallet(100);
        Hold hold = place(wallet, merchant(), 80);

        assertThatThrownBy(() -> holds.captureHold(hold.getId(), 81)).isInstanceOf(InvalidEntryException.class);
        assertThatThrownBy(() -> holds.captureHold(hold.getId(), 0)).isInstanceOf(InvalidEntryException.class);

        assertThat(reload(hold.getId()).getStatus()).isEqualTo(HoldStatus.ACTIVE);   // nothing changed
        assertThat(balance(wallet).getHeld()).isEqualTo(80);
    }

    @Test
    void aCapturedHoldCannotBeCapturedOrVoidedAgain() {
        UUID wallet = fundedWallet(100);
        UUID shop = merchant();
        Hold hold = place(wallet, shop, 80);
        holds.captureHold(hold.getId(), 80);

        assertThatThrownBy(() -> holds.captureHold(hold.getId(), 80))
                .isInstanceOf(HoldNotActiveException.class)
                .hasMessageContaining("CAPTURED");
        assertThatThrownBy(() -> holds.voidHold(hold.getId()))
                .isInstanceOf(HoldNotActiveException.class);

        assertThat(balance(wallet).getPosted()).isEqualTo(20);   // charged once
        assertThat(balance(shop).getPosted()).isEqualTo(80);
    }

    // ---------------------------------------------------------------- void

    @Test
    void voidGivesTheMoneyBackWithoutAnyEntry() {
        UUID wallet = fundedWallet(100);
        Hold hold = place(wallet, merchant(), 80);

        holds.voidHold(hold.getId());

        assertThat(balance(wallet).getPosted()).isEqualTo(100);
        assertThat(balance(wallet).getHeld()).isZero();
        assertThat(postingCount(wallet)).isEqualTo(1);           // still only the top-up
        assertThat(reload(hold.getId()).getStatus()).isEqualTo(HoldStatus.VOIDED);

        assertThatThrownBy(() -> holds.captureHold(hold.getId(), 10))
                .isInstanceOf(HoldNotActiveException.class);
    }

    @Test
    void anUnknownHoldIsNotFound() {
        UUID missing = UUID.randomUUID();
        assertThatThrownBy(() -> holds.captureHold(missing, 10)).isInstanceOf(HoldNotFoundException.class);
        assertThatThrownBy(() -> holds.voidHold(missing)).isInstanceOf(HoldNotFoundException.class);
    }

    // ---------------------------------------------------------------- expiry

    @Test
    void expiryReleasesOnlyHoldsWhoseTimeIsUp() {
        UUID wallet = fundedWallet(100);
        UUID shop = merchant();
        Hold old = place(wallet, shop, 30);
        Hold fresh = place(wallet, shop, 40);
        makeDue(old.getId());

        expireAllDue();

        assertThat(reload(old.getId()).getStatus()).isEqualTo(HoldStatus.EXPIRED);
        assertThat(reload(fresh.getId()).getStatus()).isEqualTo(HoldStatus.ACTIVE);
        assertThat(balance(wallet).getHeld()).isEqualTo(40);     // only the fresh one is still held
        assertThat(balance(wallet).getPosted()).isEqualTo(100);  // expiry moves no money
    }

    @Test
    void aHoldPastItsTimeCannotBeCapturedEvenBeforeTheJobRuns() {
        UUID wallet = fundedWallet(100);
        Hold hold = place(wallet, merchant(), 80);
        makeDue(hold.getId());                                   // time is up, but status is still ACTIVE

        assertThatThrownBy(() -> holds.captureHold(hold.getId(), 80))
                .isInstanceOf(HoldNotActiveException.class)
                .hasMessageContaining("expired");
        assertThat(balance(wallet).getPosted()).isEqualTo(100);

        expireAllDue();                                          // then the job tidies it up
        assertThat(reload(hold.getId()).getStatus()).isEqualTo(HoldStatus.EXPIRED);
        assertThat(balance(wallet).getHeld()).isZero();
    }

    @Test
    void theJobExpiresMoreThanOneBatch() {
        UUID wallet = fundedWallet(250);
        UUID shop = merchant();
        for (int i = 0; i < 250; i++) {                          // 2.5 batches of 100
            place(wallet, shop, 1);
        }
        jdbc.update("UPDATE hold SET expires_at = now() - interval '1 minute' WHERE account_id = ?", wallet);

        new HoldExpiryJob(holds).run();                          // the real job method, called by hand

        List<HoldStatus> statuses = jdbc.queryForList(
                "SELECT status FROM hold WHERE account_id = ?", String.class, wallet)
                .stream().map(HoldStatus::valueOf).toList();
        assertThat(statuses).hasSize(250).containsOnly(HoldStatus.EXPIRED);
        assertThat(balance(wallet).getHeld()).isZero();
    }
}
