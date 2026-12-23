package com.kosh.mcp.tools;

import java.time.Instant;
import java.util.UUID;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

import com.kosh.mcp.ledger.LedgerClient;
import com.kosh.mcp.ledger.dto.BalanceAsOfView;
import com.kosh.mcp.ledger.dto.BalanceView;
import com.kosh.mcp.ledger.dto.EntryView;
import com.kosh.mcp.ledger.dto.FeeView;
import com.kosh.mcp.ledger.dto.LimitsView;
import com.kosh.mcp.ledger.dto.StatementView;

/**
 * The MCP tools: each public @McpTool method becomes one tool the model can call.
 * All of them are read-only: they only call LedgerClient, which only sends GET requests.
 */
@Component
public class LedgerTools {

    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 50;

    private final LedgerClient ledger;

    public LedgerTools(LedgerClient ledger) {
        this.ledger = ledger;
    }

    @McpTool(name = "get_balance", title = "Get account balance",
        description = """
            Current balance of one Kosh account (customer wallet, merchant or system account).
            Returns posted, held and available. All amounts are in PAISE (100 paise = 1 rupee).
            available = posted - held; held is money reserved by active card-style holds.""",
        annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public BalanceView getBalance(@McpToolParam(description = "Account id, a UUID") UUID accountId) {
        return ledger.getBalance(accountId);
    }

    @McpTool(name = "get_balance_as_of", title = "Get balance at a past time",
        description = """
            Posted balance of one Kosh account at a past point in time, rebuilt from the ledger's postings
            (postings at exactly that instant are included). Amount in PAISE (100 paise = 1 rupee).
            Only posted is returned: holds have no history. A time before the account existed gives 0.""",
        annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public BalanceAsOfView getBalanceAsOf(
            @McpToolParam(description = "Account id, a UUID") UUID accountId,
            @McpToolParam(description = "ISO-8601 instant in UTC, e.g. 2026-12-01T00:00:00Z") Instant at) {
        return ledger.getBalanceAsOf(accountId, at);
    }

    @McpTool(name = "get_statement", title = "Get account statement",
        description = """
            One page of an account's statement lines, NEWEST FIRST (page 0 = most recent).
            Each line is one posting: amount in PAISE (100 paise = 1 rupee), positive = money in, negative = money out.
            Optional filters: from (inclusive) and to (exclusive) as ISO-8601 instants, and entry type, one of
            TOP_UP, TRANSFER, PAYMENT_CAPTURE, REFUND, PAYOUT_DEBIT, PAYOUT_SETTLE, PAYOUT_REVERSAL, SUSPENSE, ADJUSTMENT.
            Page size defaults to 20 and is capped at 50; ask for page 1, 2, ... to see older lines.
            totalElements and totalPages say how much there is in total.""",
        annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public StatementView getStatement(
            @McpToolParam(description = "Account id, a UUID") UUID accountId,
            @McpToolParam(description = "Only lines posted at or after this ISO-8601 instant, e.g. 2026-12-01T00:00:00Z", required = false) Instant from,
            @McpToolParam(description = "Only lines posted before this ISO-8601 instant", required = false) Instant to,
            @McpToolParam(description = "Only this entry type, e.g. TRANSFER", required = false) String type,
            @McpToolParam(description = "Page number, 0 = newest. Default 0", required = false) Integer page,
            @McpToolParam(description = "Lines per page, 1 to 50. Default 20", required = false) Integer size) {
        int p = (page == null || page < 0) ? 0 : page;
        int s = (size == null) ? DEFAULT_PAGE_SIZE : Math.clamp(size, 1, MAX_PAGE_SIZE);
        return ledger.getStatement(accountId, from, to, type, p, s);
    }

    @McpTool(name = "get_entry", title = "Get journal entry",
        description = """
            One journal entry (a single money movement, e.g. a transfer or a top-up) with all of its postings.
            Postings always sum to zero. Amounts in PAISE (100 paise = 1 rupee):
            negative = money leaves that account, positive = money arrives.
            Entry ids come from the entryId field of statement lines.""",
        annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public EntryView getEntry(@McpToolParam(description = "Journal entry id, a UUID (entryId in statement lines)") UUID entryId) {
        return ledger.getEntry(entryId);
    }

    @McpTool(name = "get_merchant_fee", title = "Get merchant fee rate",
        description = """
            The fee rate charged to one merchant on each captured payment, in basis points (rateBps):
            1 bp = 0.01%, so 199 = 1.99% and 10000 = 100%. The fee on a payment is rounded half up to whole paise
            and goes to the FEE_REVENUE system account.""",
        annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public FeeView getMerchantFee(@McpToolParam(description = "Merchant account id, a UUID") UUID merchantId) {
        return ledger.getFee(merchantId);
    }

    @McpTool(name = "get_wallet_limits", title = "Get wallet limits",
        description = """
            Limits on one customer wallet, all amounts in PAISE (100 paise = 1 rupee):
            maxBalance, dailyOutLimit and maxSinglePayment (null = no limit),
            and usedToday = money already sent from the wallet today (India time, resets at midnight IST).""",
        annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public LimitsView getWalletLimits(@McpToolParam(description = "Customer wallet id, a UUID") UUID walletId) {
        return ledger.getLimits(walletId);
    }
}
