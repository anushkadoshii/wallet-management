package com.kosh.ledger.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.kosh.ledger.domain.Hold;

import jakarta.persistence.LockModeType;

public interface HoldRepository extends JpaRepository<Hold,UUID> {
    
    Optional<Hold> findByPaymentId(String paymentId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(value = """
        SELECT h FROM Hold h WHERE h.id = :id""")
    Optional<Hold> findByIdForUpdate(@Param("id") UUID id);

    @Query(value = """
        SELECT * FROM hold
        WHERE status = 'ACTIVE' AND expires_at <= :now
        ORDER BY expires_at
        LIMIT :limit 
        FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<Hold> lockExpired(@Param("now") Instant now, @Param("limit") int limit);

}
