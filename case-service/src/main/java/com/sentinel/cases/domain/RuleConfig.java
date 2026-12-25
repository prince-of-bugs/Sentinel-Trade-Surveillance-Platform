package com.sentinel.cases.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Tunable thresholds per rule (seeded by V1, edited from the admin page later). */
@Entity
@Table(name = "rule_config")
public class RuleConfig {

    @Id
    @Column(name = "rule_type")
    private String ruleType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String thresholds;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected RuleConfig() {
    }

    public String getRuleType() { return ruleType; }
    public String getThresholds() { return thresholds; }
    public void setThresholds(String thresholds) { this.thresholds = thresholds; this.updatedAt = Instant.now(); }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; this.updatedAt = Instant.now(); }
    public Instant getUpdatedAt() { return updatedAt; }
}
