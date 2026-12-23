package com.kosh.mcp.ledger;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import com.kosh.mcp.ledger.dto.ApiErrorView;
import com.kosh.mcp.ledger.dto.BalanceAsOfView;
import com.kosh.mcp.ledger.dto.BalanceView;
import com.kosh.mcp.ledger.dto.EntryView;
import com.kosh.mcp.ledger.dto.FeeView;
import com.kosh.mcp.ledger.dto.LimitsView;
import com.kosh.mcp.ledger.dto.StatementView;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** The only class that talks HTTP to ledger-service. GET calls only: this is what keeps the MCP server read-only. */
@Component
public class LedgerClient {

    static final String UNAVAILABLE = "ledger-service is not reachable right now; try again later";

    private final RestClient rest;
    private final JsonMapper json;

    public LedgerClient(RestClient.Builder builder, LedgerClientProperties props, JsonMapper json) {
        this.json = json;
        this.rest = builder
            .baseUrl(props.baseUrl().toString())
            .defaultStatusHandler(HttpStatusCode::is4xxClientError, (request, response) -> {
                throw toException(response);
            })
            // ledger answered, but with 5xx: its problem, not the caller's -> "unavailable"
            .defaultStatusHandler(HttpStatusCode::is5xxServerError, (request, response) -> {
                throw new LedgerUnavailableException(UNAVAILABLE + " (HTTP " + response.getStatusCode().value() + ")", null);
            })
            .build();
    }

    public BalanceView getBalance(UUID accountId) {
        return call(() -> rest.get()
                .uri("/api/v1/accounts/{id}/balance", accountId)
                .retrieve().body(BalanceView.class));
    }

    public BalanceAsOfView getBalanceAsOf(UUID accountId, Instant at) {
        return call(() -> rest.get()
                .uri(b -> b.path("/api/v1/accounts/{id}/balance/as-of")
                    .queryParam("at", at)
                    .build(accountId))
                .retrieve()
                .body(BalanceAsOfView.class));
    }

    public StatementView getStatement(UUID accountId, Instant from, Instant to, String type, int page, int size) {
        return call(() -> rest.get()
            .uri(b -> b.path("/api/v1/accounts/{id}/statement")
                .queryParamIfPresent("from", Optional.ofNullable(from))
                .queryParamIfPresent("to", Optional.ofNullable(to))
                .queryParamIfPresent("type", Optional.ofNullable(type))
                .queryParam("page", page)
                .queryParam("size", size)
                .build(accountId))
            .retrieve()
            .body(StatementView.class));
    }

    public EntryView getEntry(UUID entryId) {
        return call(() -> rest.get()
            .uri("/api/v1/entries/{id}", entryId)
            .retrieve()
            .body(EntryView.class));
    }

    public FeeView getFee(UUID merchantId) {
        return call(() -> rest.get()
            .uri("/api/v1/fees/{merchantId}", merchantId)
            .retrieve()
            .body(FeeView.class));
    }

    public LimitsView getLimits(UUID walletId) {
        return call(() -> rest.get()
            .uri("/api/v1/limits/{walletId}", walletId)
            .retrieve()
            .body(LimitsView.class));
    }

    /** Runs one request; a refused connection or a timeout becomes LedgerUnavailableException. */
    private <T> T call(Supplier<T> request) {
        try {
            return request.get();
        } catch (ResourceAccessException e) {
            // ledger never answered (down, or slower than read-timeout): there is no response to handle
            throw new LedgerUnavailableException(UNAVAILABLE, e);
        }
    }

    private LedgerApiException toException(ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        String message;
        try {
            ApiErrorView error = json.readValue(response.getBody(), ApiErrorView.class);
            message = error.message();
        } catch (JacksonException e) {
            message = response.getStatusText();
        }
        return new LedgerApiException(status, "Ledger returned " + status + ": " + message);
    }
}
