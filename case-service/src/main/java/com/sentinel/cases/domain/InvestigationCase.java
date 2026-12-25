package com.sentinel.cases.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

/**
 * An analyst's investigation of one alert. {@code @Version} turns on optimistic locking: Hibernate
 * adds {@code WHERE version = ?} to every update, so if two analysts edit the same case the second
 * save fails with an OptimisticLockingFailureException instead of silently overwriting the first.
 */
@Entity
@Table(name = "investigation_case")
public class InvestigationCase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "alert_id", nullable = false, unique = true)
    private String alertId;

    private String assignee;

    @Column(nullable = false)
    private String status = "OPEN";

    private String disposition;

    @Column(name = "ai_summary")
    private String aiSummary;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt = Instant.now();

    @Column(name = "closed_at")
    private Instant closedAt;

    @Version
    private Long version;

    protected InvestigationCase() {
    }

    public InvestigationCase(String alertId) {
        this.alertId = alertId;
    }

    public Long getId() { return id; }
    public String getAlertId() { return alertId; }
    public String getAssignee() { return assignee; }
    public void setAssignee(String assignee) { this.assignee = assignee; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDisposition() { return disposition; }
    public void setDisposition(String disposition) { this.disposition = disposition; }
    public String getAiSummary() { return aiSummary; }
    public void setAiSummary(String aiSummary) { this.aiSummary = aiSummary; }
    public Instant getOpenedAt() { return openedAt; }
    public Instant getClosedAt() { return closedAt; }
    public void setClosedAt(Instant closedAt) { this.closedAt = closedAt; }
    public Long getVersion() { return version; }
}
