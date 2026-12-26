package com.sentinel.cases.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A surveillance alert. Written by the consumer (native insert), read by the REST API later. */
@Entity
@Table(name = "alert")
public class Alert {

    @Id
    private String id;

    @Column(name = "rule_type", nullable = false)
    private String ruleType;

    @Column(nullable = false)
    private String severity;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(nullable = false)
    private String symbol;

    @Column(nullable = false)
    private String summary;

    @Column(name = "risk_score")
    private Short riskScore;

    @Column(nullable = false)
    private String status;

    /** Evidence blob shown as a timeline in the UI, stored as PostgreSQL jsonb. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String evidence;

    @Column(name = "raised_at", nullable = false)
    private Instant raisedAt;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    protected Alert() {
    }

    public String getId() { return id; }
    public String getRuleType() { return ruleType; }
    public String getSeverity() { return severity; }
    public String getAccountId() { return accountId; }
    public String getSymbol() { return symbol; }
    public String getSummary() { return summary; }
    public Short getRiskScore() { return riskScore; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getEvidence() { return evidence; }
    public Instant getRaisedAt() { return raisedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
