package com.kosh.ledger.integration;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.kosh.ledger.TestcontainersConfiguration;
import com.kosh.ledger.domain.AccountType;
import com.kosh.ledger.service.AccountService;
import com.kosh.ledger.service.LedgerService;

/** GET/PUT /fees and /limits over (fake) HTTP. Same annotations as IdempotencyIntegrationTest: shared context. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class FeesAndLimitsApiTest {

    @Autowired MockMvc mvc;
    @Autowired AccountService accountService;
    @Autowired LedgerService ledger;

    private UUID wallet(long amount) {
        UUID id = accountService.create("api-" + UUID.randomUUID(), AccountType.CUSTOMER_WALLET).getId();
        if (amount > 0) {
            ledger.topUp("api-" + UUID.randomUUID(), id, amount);
        }
        return id;
    }

    private UUID merchant() {
        return accountService.create("api-shop-" + UUID.randomUUID(), AccountType.MERCHANT).getId();
    }

    private ResultActions putJson(String url, String body) throws Exception {
        return mvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void feeCanBeSetAndReadBack() throws Exception {
        UUID shop = merchant();

        mvc.perform(get("/api/v1/fees/" + shop))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rateBps").value(0));             // no rule yet

        putJson("/api/v1/fees/" + shop, """
                {"rateBps": 199}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchantId").value(shop.toString()))
                .andExpect(jsonPath("$.rateBps").value(199));

        mvc.perform(get("/api/v1/fees/" + shop)).andExpect(jsonPath("$.rateBps").value(199));
    }

    @Test
    void badFeeRequestsAreRejected() throws Exception {
        UUID shop = merchant();
        putJson("/api/v1/fees/" + shop, """
                {"rateBps": 10001}""").andExpect(status().isBadRequest());        // @Max
        putJson("/api/v1/fees/" + shop, "{}").andExpect(status().isBadRequest());  // @NotNull
        putJson("/api/v1/fees/" + wallet(0), """
                {"rateBps": 100}""").andExpect(status().isUnprocessableContent()); // not a merchant
        mvc.perform(get("/api/v1/fees/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void limitsCanBeSetAndShowTodaysUsage() throws Exception {
        UUID asha = wallet(5_000);

        putJson("/api/v1/limits/" + asha, """
                {"dailyOutLimit": 1000, "maxSinglePayment": 800}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.walletId").value(asha.toString()))
                .andExpect(jsonPath("$.maxBalance").doesNotExist())              // left out = null = off
                .andExpect(jsonPath("$.dailyOutLimit").value(1000))
                .andExpect(jsonPath("$.usedToday").value(0));

        ledger.transfer("api-" + UUID.randomUUID(), asha, wallet(0), 300);

        mvc.perform(get("/api/v1/limits/" + asha))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxSinglePayment").value(800))
                .andExpect(jsonPath("$.usedToday").value(300));
    }

    @Test
    void badLimitRequestsAreRejected() throws Exception {
        putJson("/api/v1/limits/" + wallet(0), """
                {"maxBalance": 0}""").andExpect(status().isBadRequest());           // @Positive
        putJson("/api/v1/limits/" + merchant(), "{}").andExpect(status().isUnprocessableContent());
        mvc.perform(get("/api/v1/limits/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void aTransferOverTheLimitIs422WithTheReason() throws Exception {
        UUID asha = wallet(5_000);
        putJson("/api/v1/limits/" + asha, """
                {"maxSinglePayment": 100}""").andExpect(status().isOk());

        mvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "api-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccountId": "%s", "toAccountId": "%s", "amount": 101}
                                """.formatted(asha, wallet(0))))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Max Single Payment")));
    }
}
