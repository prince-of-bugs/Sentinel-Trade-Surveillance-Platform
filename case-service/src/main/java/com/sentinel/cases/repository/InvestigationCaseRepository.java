package com.sentinel.cases.repository;

import com.sentinel.cases.domain.InvestigationCase;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface InvestigationCaseRepository extends JpaRepository<InvestigationCase, Long>, JpaSpecificationExecutor<InvestigationCase> {

    boolean existsByAlertId(String alertId);
}
