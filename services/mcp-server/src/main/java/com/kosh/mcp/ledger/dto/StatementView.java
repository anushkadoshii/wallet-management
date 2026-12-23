package com.kosh.mcp.ledger.dto;

import java.util.List;

public record StatementView(
    List<StatementLineView> lines,
    int page,
    int size,
    long totalElements,
    int totalPages) {
}
