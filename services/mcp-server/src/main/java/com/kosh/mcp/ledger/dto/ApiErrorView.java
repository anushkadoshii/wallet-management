package com.kosh.mcp.ledger.dto;

public record ApiErrorView(
    int status,
    String error,
    String message) {
        
}
