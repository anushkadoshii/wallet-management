package com.kosh.mcp.ledger.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EntryView(
    UUID id,
    String requestId,
    String type,
    String referenceType,
    String referenceId,
    String description,
    String actor,
    Instant postedAt,
    List<PostingView> postings) {
}
