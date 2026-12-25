package com.sentinel.cases.repository;

import com.sentinel.cases.domain.RuleConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RuleConfigRepository extends JpaRepository<RuleConfig, String> {
}
