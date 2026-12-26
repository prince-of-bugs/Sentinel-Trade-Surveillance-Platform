package com.sentinel.cases.web;

import com.sentinel.cases.domain.Alert;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** What the API exposes about an alert. Entities stay internal so a column change never breaks clients. */
public final class AlertDtos {

    private AlertDtos() {
    }

    @Schema(description = "Alert as shown in the queue (no evidence)")
    public record AlertSummary(String id, String ruleType, String severity, String accountId, String symbol,
                               String summary, Short riskScore, String status, Instant raisedAt) {
        public static AlertSummary from(Alert a) {
            return new AlertSummary(a.getId(), a.getRuleType(), a.getSeverity(), a.getAccountId(), a.getSymbol(),
                    a.getSummary(), a.getRiskScore(), a.getStatus(), a.getRaisedAt());
        }
    }

    @Schema(description = "Alert with its evidence blob (order IDs etc.) for the timeline view")
    public record AlertDetail(String id, String ruleType, String severity, String accountId, String symbol,
                              String summary, Short riskScore, String status, JsonNode evidence, Instant raisedAt,
                              Instant createdAt) {
        public static AlertDetail from(Alert a, JsonNode evidence) {
            return new AlertDetail(a.getId(), a.getRuleType(), a.getSeverity(), a.getAccountId(), a.getSymbol(),
                    a.getSummary(), a.getRiskScore(), a.getStatus(), evidence, a.getRaisedAt(), a.getCreatedAt());
        }
    }
}
