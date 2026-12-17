package com.kosh.ledger.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.kosh.ledger.domain.WalletLimit;
import com.kosh.ledger.service.LimitService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/limits")
public class LimitController {

    private final LimitService limits;

    public LimitController(LimitService limits) {
        this.limits = limits;
    }

    @GetMapping("/{walletId}")
    public LimitResponse get(@PathVariable UUID walletId) {
        WalletLimit limit = limits.get(walletId);
        return LimitResponse.from(limit, limits.outflowToday(walletId));
    }

    @PutMapping("/{walletId}")
    public LimitResponse set(@PathVariable UUID walletId, @Valid @RequestBody LimitRequest req) {
        WalletLimit limit = limits.set(walletId, req.maxBalance(), req.dailyOutLimit(), req.maxSinglePayment());
        return LimitResponse.from(limit, limits.outflowToday(walletId));
    }
}
