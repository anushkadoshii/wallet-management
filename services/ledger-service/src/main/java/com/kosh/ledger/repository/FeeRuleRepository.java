package com.kosh.ledger.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.kosh.ledger.domain.FeeRule;

public interface FeeRuleRepository extends JpaRepository<FeeRule, UUID> {
    
}
