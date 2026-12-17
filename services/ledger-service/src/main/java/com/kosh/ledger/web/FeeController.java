package com.kosh.ledger.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.kosh.ledger.domain.FeeRule;
import com.kosh.ledger.service.FeeService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/fees")
public class FeeController {

    private final FeeService fees;

    public FeeController(FeeService fees) {
        this.fees = fees;
    }

    @GetMapping("/{merchantId}")
    public FeeResponse get(@PathVariable UUID merchantId) {
        return new FeeResponse(merchantId, fees.getRate(merchantId));
    }

    @PutMapping("/{merchantId}")
    public FeeResponse set(@PathVariable UUID merchantId, @Valid @RequestBody FeeRequest req) {
        FeeRule rule = fees.setRate(merchantId, req.rateBps());
        return new FeeResponse(rule.getMerchantAccountId(), rule.getRateBps());
    }
}
