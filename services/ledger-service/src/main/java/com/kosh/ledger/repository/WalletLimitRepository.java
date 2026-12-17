package com.kosh.ledger.repository;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.kosh.ledger.domain.WalletLimit;

public interface WalletLimitRepository extends JpaRepository<WalletLimit, UUID> {
    
    // daily_outflow has no entity of its own: its two queries live here, next to the limits they enforce.

    /** Adds amount to the day's total, but only if the new total stays within :limit. Returns rows changed (0 = over). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query (value = """
        INSERT INTO daily_outflow (account_id, day, total_out)
        VALUES (:accountId, :day, :amount)
        ON CONFLICT (account_id, day) DO UPDATE
            SET total_out = daily_outflow.total_out + EXCLUDED.total_out
            WHERE daily_outflow.total_out + EXCLUDED.total_out <= :limit
        """, nativeQuery = true)
    int addOutflow(@Param("accountId") UUID accountId, @Param("day") LocalDate day, @Param("amount") long amount, @Param("limit") long limit);

    @Query(value = """
        SELECT total_out FROM daily_outflow
        WHERE account_id = :accountId AND day = :day
        """, nativeQuery = true)
    Optional<Long> outflowOn(@Param("accountId") UUID accountId, @Param("day") LocalDate day);
    
}
