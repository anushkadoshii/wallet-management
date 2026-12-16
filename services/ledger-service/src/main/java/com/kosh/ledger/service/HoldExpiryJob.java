package com.kosh.ledger.service;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component 
@ConditionalOnProperty(name = "kosh.ledger.hold-expiry-job.enabled", havingValue = "true", matchIfMissing = true)
public class HoldExpiryJob {

    private final static Logger log = LoggerFactory.getLogger(HoldExpiryJob.class);
    private final HoldService holdService;

    public HoldExpiryJob(HoldService holdService) {
        this.holdService = holdService;
    }

    @Scheduled(fixedDelayString = "${kosh.ledger.hold-expiry-job.interval:PT30S}")
    public void run() {
        try {
            int total = 0;
            int expired;
            do {
                expired = holdService.expireDue(Instant.now());
                total += expired;
            } while (expired == HoldService.EXPIRY_BATCH);
            if (total > 0) {
                log.info("Expired {} holds", total);
            }
        } catch (RuntimeException e) {
            log.error("Hold expiry run failed: will try again next interval", e);
        }
    }
}
