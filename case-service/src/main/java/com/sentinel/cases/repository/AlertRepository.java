package com.sentinel.cases.repository;

import com.sentinel.cases.domain.Alert;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AlertRepository extends JpaRepository<Alert, String>, JpaSpecificationExecutor<Alert> {

    /**
     * Native insert so the JSON evidence is cast to jsonb explicitly. {@code ON CONFLICT (id) DO NOTHING}
     * is a second safety net: the same alertId can never produce two rows.
     *
     * @return rows inserted (1, or 0 if the alert already existed)
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            INSERT INTO alert (id, rule_type, severity, account_id, symbol, summary, risk_score, evidence, raised_at)
            VALUES (:id, :ruleType, :severity, :accountId, :symbol, :summary, :riskScore, CAST(:evidence AS jsonb), :raisedAt)
            ON CONFLICT (id) DO NOTHING
            """)
    int insertIfAbsent(@Param("id") String id, @Param("ruleType") String ruleType,
                       @Param("severity") String severity, @Param("accountId") String accountId,
                       @Param("symbol") String symbol, @Param("summary") String summary,
                       @Param("riskScore") Short riskScore, @Param("evidence") String evidence,
                       @Param("raisedAt") Instant raisedAt);
}
