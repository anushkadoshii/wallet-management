package com.kosh.ledger.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record FeeRequest(@NotNull @Min(0) @Max(10000) Integer rateBps) {
    
}
