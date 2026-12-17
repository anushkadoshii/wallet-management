package com.kosh.ledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import com.kosh.ledger.TestcontainersConfiguration;
import com.kosh.ledger.domain.AccountType;
import com.kosh.ledger.domain.Hold;
import com.kosh.ledger.domain.HoldStatus;
import com.kosh.ledger.domain.Posting;
import com.kosh.ledger.invariant.InvariantChecker;
import com.kosh.ledger.repository.AccountRepository;
import com.kosh.ledger.repository.BalanceRepository;
import com.kosh.ledger.repository.HoldRepository;
import com.kosh.ledger.repository.JournalEntryRepository;
import com.kosh.ledger.service.AccountService;
import com.kosh.ledger.service.FeeService;
import com.kosh.ledger.service.HoldService;
import com.kosh.ledger.service.InvalidEntryException;
import com.kosh.ledger.service.LedgerService;
import com.kosh.ledger.service.LimitExceededException;
import com.kosh.ledger.service.LimitService;

/**
 * Day 20: fees on capture, and the three wallet limits, against a real Postgres.
 * Same annotations as HoldServiceTest, so Spring reuses that test's context (and container).
 */
@SpringBootTest(properties = "kosh.ledger.hold-expiry-job.enabled=false")
@Import(TestcontainersConfiguration.class)
class FeesAndLimitsTest {

    @Autowired FeeService fees;
    @Autowired LimitService limits;
    @Autowired HoldService holds;
    @Autowired HoldRepository holdRepository;
    @Autowired LedgerService ledger;
    @Autowired AccountService accountService;
    @Autowired AccountRepository accounts;
    @Autowired BalanceRepository balances;
    @Autowired JournalEntryRepository entries;
    @Autowired InvariantChecker checker;

    @AfterEach
    void booksStillBalance() {
        assertThat(checker.check()).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

    private UUID wallet(long amount) {
        UUID id = accountService.create("fl-" + UUID.randomUUID(), AccountType.CUSTOMER_WALLET).getId();
        if (amount > 0) {
            ledger.topUp("fl-" + UUID.randomUUID(), id, amount);
        }
        return id;
    }

    private UUID merchant() {
        return accountService.create("fl-shop-" + UUID.randomUUID(), AccountType.MERCHANT).getId();
    }

    private long posted(UUID accountId) {
        return balances.findById(accountId).orElseThrow().getPosted();
    }

    private UUID feeRevenue() {
        return accounts.findByType(AccountType.FEE_REVENUE).orElseThrow().getId();
    }

    private UUID send(UUID from, UUID to, long amount) {
        return ledger.transfer("fl-" + UUID.randomUUID(), from, to, amount);
    }

    private Hold place(UUID wallet, UUID shop, long amount) {
        return holds.placeHold("fl-pay-" + UUID.randomUUID(), wallet, shop, amount);
    }

    // ---------------------------------------------------------------- fees

    @Test
    void captureTakesTheMerchantFeeIntoFeeRevenue() {
        UUID asha = wallet(20_000);
        UUID chaiPoint = merchant();
        fees.setRate(chaiPoint, 200);                       // 2%
        long feeRevenueBefore = posted(feeRevenue());

        Hold hold = place(asha, chaiPoint, 12_000);
        UUID entryId = holds.captureHold(hold.getId(), 12_000);

        // the design doc's table: -12,000 / +11,760 / +240
        assertThat(entries.findWithPostingsById(entryId).orElseThrow().getPostings())
                .extracting(Posting::getAccountId, Posting::getAmount)
                .containsExactlyInAnyOrder(
                        tuple(asha, -12_000L),
                        tuple(chaiPoint, 11_760L),
                        tuple(feeRevenue(), 240L));
        assertThat(posted(asha)).isEqualTo(8_000);
        assertThat(posted(chaiPoint)).isEqualTo(11_760);
        assertThat(posted(feeRevenue()) - feeRevenueBefore).isEqualTo(240);
    }

    @Test
    void partialCaptureChargesTheFeeOnlyOnWhatWasCaptured() {
        UUID asha = wallet(10_000);
        UUID shop = merchant();
        fees.setRate(shop, 199);                            // 1.99%

        Hold hold = place(asha, shop, 10_000);
        holds.captureHold(hold.getId(), 5_000);             // 5,000 x 1.99% = 99.5 -> 100

        assertThat(posted(asha)).isEqualTo(5_000);
        assertThat(posted(shop)).isEqualTo(4_900);
    }

    @Test
    void noFeeRuleMeansNoFeeLine() {
        UUID asha = wallet(1_000);
        UUID shop = merchant();                             // no fee_rule row -> 0 bps

        UUID entryId = holds.captureHold(place(asha, shop, 1_000).getId(), 1_000);

        // 2 lines, not 3: a "+0 to FEE_REVENUE" line would be rejected by validate()
        assertThat(entries.findWithPostingsById(entryId).orElseThrow().getPostings())
                .extracting(Posting::getAccountId, Posting::getAmount)
                .containsExactlyInAnyOrder(tuple(asha, -1_000L), tuple(shop, 1_000L));
    }

    @Test
    void aTinyCaptureCanRoundTheFeeDownToZero() {
        UUID asha = wallet(100);
        UUID shop = merchant();
        fees.setRate(shop, 100);                            // 1% of 49 paise = 0.49 -> 0

        UUID entryId = holds.captureHold(place(asha, shop, 49).getId(), 49);

        assertThat(entries.findWithPostingsById(entryId).orElseThrow().getPostings()).hasSize(2);
        assertThat(posted(shop)).isEqualTo(49);
    }

    @Test
    void aHundredPercentFeeLeavesNoMerchantLine() {
        UUID asha = wallet(500);
        UUID shop = merchant();
        fees.setRate(shop, 10_000);                         // silly, but allowed: merchant line would be 0

        UUID entryId = holds.captureHold(place(asha, shop, 500).getId(), 500);

        assertThat(entries.findWithPostingsById(entryId).orElseThrow().getPostings())
                .extracting(Posting::getAccountId, Posting::getAmount)
                .containsExactlyInAnyOrder(tuple(asha, -500L), tuple(feeRevenue(), 500L));
    }

    @Test
    void settingARateAgainReplacesIt() {
        UUID shop = merchant();
        fees.setRate(shop, 150);
        fees.setRate(shop, 75);

        assertThat(fees.rateFor(shop)).isEqualTo(75);
        assertThat(fees.getRate(shop)).isEqualTo(75);
    }

    @Test
    void feesAreOnlyForMerchantsAndMustBeInRange() {
        UUID shop = merchant();
        assertThatThrownBy(() -> fees.setRate(wallet(0), 100)).isInstanceOf(InvalidEntryException.class);
        assertThatThrownBy(() -> fees.setRate(shop, -1)).isInstanceOf(InvalidEntryException.class);
        assertThatThrownBy(() -> fees.setRate(shop, 10_001)).isInstanceOf(InvalidEntryException.class);
        assertThat(fees.rateFor(shop)).isZero();            // nothing was saved
    }

    // ---------------------------------------------------------------- max single payment

    @Test
    void maxSinglePaymentStopsBigTransfersAndHolds() {
        UUID asha = wallet(10_000);
        UUID ravi = wallet(0);
        UUID shop = merchant();
        limits.set(asha, null, null, 2_000L);

        assertThatThrownBy(() -> send(asha, ravi, 2_001)).isInstanceOf(LimitExceededException.class);
        assertThatThrownBy(() -> place(asha, shop, 2_001)).isInstanceOf(LimitExceededException.class);
        send(asha, ravi, 2_000);                            // exactly the limit is fine

        assertThat(posted(asha)).isEqualTo(8_000);
        assertThat(balances.findById(asha).orElseThrow().getHeld()).isZero();
    }

    // ---------------------------------------------------------------- daily outflow

    @Test
    void dailyLimitAddsUpEverythingSentToday() {
        UUID asha = wallet(10_000);
        UUID ravi = wallet(0);
        limits.set(asha, null, 1_000L, null);

        send(asha, ravi, 600);
        assertThatThrownBy(() -> send(asha, ravi, 500))      // 600 + 500 > 1,000
                .isInstanceOf(LimitExceededException.class);
        send(asha, ravi, 400);                              // 600 + 400 = 1,000: exactly the limit

        assertThat(limits.outflowToday(asha)).isEqualTo(1_000);
        assertThat(posted(asha)).isEqualTo(9_000);          // the refused 500 rolled back completely
        assertThat(posted(ravi)).isEqualTo(1_000);
    }

    @Test
    void theFirstPaymentOfTheDayIsCheckedToo() {
        UUID asha = wallet(10_000);
        limits.set(asha, null, 1_000L, null);

        // no daily_outflow row yet: the INSERT branch of the upsert has no WHERE, so Java must catch this
        assertThatThrownBy(() -> send(asha, wallet(0), 1_001)).isInstanceOf(LimitExceededException.class);
        assertThat(limits.outflowToday(asha)).isZero();
    }

    @Test
    void capturesCountTowardsTheDailyLimit() {
        UUID asha = wallet(10_000);
        UUID shop = merchant();
        limits.set(asha, null, 1_000L, null);

        holds.captureHold(place(asha, shop, 700).getId(), 700);
        assertThat(limits.outflowToday(asha)).isEqualTo(700);

        // the hold pre-check sees the 700 already sent
        assertThatThrownBy(() -> place(asha, shop, 400)).isInstanceOf(LimitExceededException.class);
        place(asha, shop, 300);
    }

    @Test
    void aCaptureThatWouldBreakTheDailyLimitFailsAndTheHoldStaysActive() {
        UUID asha = wallet(10_000);
        UUID ravi = wallet(0);
        UUID shop = merchant();
        limits.set(asha, null, 1_000L, null);

        Hold hold = place(asha, shop, 800);                 // fine: nothing sent yet today
        send(asha, ravi, 500);                              // now only 500 is left for today

        assertThatThrownBy(() -> holds.captureHold(hold.getId(), 800)).isInstanceOf(LimitExceededException.class);

        // the whole capture rolled back: hold still ACTIVE and still held, no money moved
        assertThat(holdRepository.findById(hold.getId()).orElseThrow().getStatus()).isEqualTo(HoldStatus.ACTIVE);
        assertThat(balances.findById(asha).orElseThrow().getHeld()).isEqualTo(800);
        assertThat(posted(shop)).isZero();
        holds.voidHold(hold.getId());                       // tidy up
    }

    @Test
    void walletsWithoutLimitsStillCountTheirOutflow() {
        UUID asha = wallet(1_000);
        send(asha, wallet(0), 300);
        assertThat(limits.outflowToday(asha)).isEqualTo(300);   // so a limit set later today sees the truth
    }

    @Test
    void onlyCustomerWalletsAreLimitedOrCounted() {
        UUID asha = wallet(1_000);
        UUID shop = merchant();
        holds.captureHold(place(asha, shop, 1_000).getId(), 1_000);
        assertThat(limits.outflowToday(shop)).isZero();     // merchant received: no outflow anyway

        assertThatThrownBy(() -> limits.set(shop, 1L, null, null)).isInstanceOf(InvalidEntryException.class);
    }

    // ---------------------------------------------------------------- max balance

    @Test
    void maxBalanceStopsTopUpsAndIncomingTransfers() {
        UUID asha = wallet(0);
        UUID ravi = wallet(5_000);
        limits.set(asha, 3_000L, null, null);

        ledger.topUp("fl-" + UUID.randomUUID(), asha, 3_000);   // exactly the limit
        assertThatThrownBy(() -> ledger.topUp("fl-" + UUID.randomUUID(), asha, 1))
                .isInstanceOf(LimitExceededException.class);
        assertThatThrownBy(() -> send(ravi, asha, 1)).isInstanceOf(LimitExceededException.class);

        assertThat(posted(asha)).isEqualTo(3_000);
        assertThat(posted(ravi)).isEqualTo(5_000);           // Ravi's debit rolled back with it
    }

    @Test
    void nullTurnsALimitOffAgain() {
        UUID asha = wallet(5_000);
        limits.set(asha, null, null, 100L);
        assertThatThrownBy(() -> send(asha, wallet(0), 200)).isInstanceOf(LimitExceededException.class);

        limits.set(asha, null, null, null);                  // PUT replaces all three
        send(asha, wallet(0), 200);
        assertThat(limits.get(asha).getMaxSinglePayment()).isNull();
    }
}
