package com.sentinel.cases.repository;

import com.sentinel.cases.domain.InvestigationCase;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InvestigationCaseRepository extends JpaRepository<InvestigationCase, Long> {
}
