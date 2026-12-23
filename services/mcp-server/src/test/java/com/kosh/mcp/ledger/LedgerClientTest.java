package com.kosh.mcp.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.kosh.mcp.ledger.dto.BalanceView;
import com.kosh.mcp.ledger.dto.StatementView;

import tools.jackson.databind.json.JsonMapper;

/**
 * LedgerClient against a fake ledger-service. MockRestServiceServer is bound to the RestClient.Builder,
 * so every request the client sends is intercepted, checked, and answered with canned JSON.
 * Plain unit test: no Spring context, no network, no running ledger.
 */
class LedgerClientTest {

    LedgerClient client;
    MockRestServiceServer ledger;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        ledger = MockRestServiceServer.bindTo(builder).build();
        client = new LedgerClient(builder, new LedgerClientProperties(URI.create("http://ledger.test")), JsonMapper.builder().build());
    }

    static final UUID WALLET = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Test
    void balance_callsTheRightUrl_andMapsTheJson() {
        ledger.expect(requestTo("http://ledger.test/api/v1/accounts/" + WALLET + "/balance"))
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess("""
                {"accountId":"%s","posted":50000,"held":10000,"available":40000}""".formatted(WALLET),
                MediaType.APPLICATION_JSON));

        BalanceView b = client.getBalance(WALLET);

        assertThat(b).isEqualTo(new BalanceView(WALLET, 50000, 10000, 40000));
        ledger.verify();
    }

    @Test
    void statement_sendsOnlyTheFiltersThatAreSet() {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        ledger.expect(requestTo("http://ledger.test/api/v1/accounts/" + WALLET
                + "/statement?from=2026-12-01T00:00:00Z&page=2&size=5"))
            .andRespond(withSuccess("""
                {"lines":[{"postingId":"%s","entryId":"%s","entryType":"TRANSFER","amount":-300,
                  "postedAt":"2026-12-02T10:00:00Z","description":"rent","futureField":true}],
                 "page":2,"size":5,"totalElements":11,"totalPages":3}""".formatted(UUID.randomUUID(), UUID.randomUUID()),
                MediaType.APPLICATION_JSON));

        StatementView s = client.getStatement(WALLET, from, null, null, 2, 5);

        assertThat(s.lines()).hasSize(1);
        assertThat(s.lines().get(0).amount()).isEqualTo(-300);
        assertThat(s.lines().get(0).entryType()).isEqualTo("TRANSFER");
        assertThat(s.totalPages()).isEqualTo(3);
        ledger.verify();
    }

    @Test
    void notFound_becomesLedgerApiException_withLedgersOwnMessage() {
        ledger.expect(requestTo("http://ledger.test/api/v1/accounts/" + WALLET + "/balance"))
            .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON).body("""
                {"status":404,"error":"Not Found","message":"Account not found: %s",
                 "path":"/api/v1/accounts/%s/balance","timestamp":"2026-12-23T10:00:00Z","fieldErrors":{}}"""
                .formatted(WALLET, WALLET)));

        assertThatThrownBy(() -> client.getBalance(WALLET))
            .isInstanceOf(LedgerApiException.class)
            .hasMessageContaining("404")
            .hasMessageContaining("Account not found: " + WALLET)
            .satisfies(e -> assertThat(((LedgerApiException) e).getStatus()).isEqualTo(404));
    }

    @Test
    void errorWithoutJsonBody_stillGivesAReadableMessage() {
        ledger.expect(requestTo("http://ledger.test/api/v1/fees/" + WALLET))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("not json"));

        assertThatThrownBy(() -> client.getFee(WALLET))
            .isInstanceOf(LedgerApiException.class)
            .hasMessageContaining("400");
    }

    // ---- mini M2: ledger down / broken ----

    @Test
    void serverError_becomesLedgerUnavailable() {
        ledger.expect(requestTo("http://ledger.test/api/v1/accounts/" + WALLET + "/balance"))
            .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThatThrownBy(() -> client.getBalance(WALLET))
            .isInstanceOf(LedgerUnavailableException.class)
            .hasMessageContaining("not reachable")
            .hasMessageContaining("503");
    }

    @Test
    void timeoutOrRefusedConnection_becomesLedgerUnavailable_withoutLeakingTheUrl() {
        // withException makes the fake HTTP call throw an IOException, exactly what a timeout or a refused
        // connection does; RestClient wraps it in ResourceAccessException, and call() turns that into ours.
        ledger.expect(requestTo("http://ledger.test/api/v1/accounts/" + WALLET + "/balance"))
            .andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(() -> client.getBalance(WALLET))
            .isInstanceOf(LedgerUnavailableException.class)
            .hasMessageContaining("not reachable")
            .hasMessageNotContaining("ledger.test")
            .hasCauseInstanceOf(org.springframework.web.client.ResourceAccessException.class);
    }

    @Test
    void clientError_isStillLedgerApiException_notUnavailable() {
        // the 4xx path from M1 must not be swallowed by the new 5xx / timeout handling
        ledger.expect(requestTo("http://ledger.test/api/v1/accounts/" + WALLET + "/balance"))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> client.getBalance(WALLET))
            .isInstanceOf(LedgerApiException.class)
            .isNotInstanceOf(LedgerUnavailableException.class);
    }
}
