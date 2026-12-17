package com.kosh.ledger.web;

import jakarta.validation.constraints.Positive;

public record LimitRequest(@Positive Long maxBalance, @Positive Long dailyOutLimit, @Positive Long maxSinglePayment) {
    
}
