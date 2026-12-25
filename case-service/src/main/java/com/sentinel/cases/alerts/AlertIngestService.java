package com.sentinel.cases.alerts;

import com.sentinel.cases.repository.AlertRepository;
import com.sentinel.cases.repository.ProcessedEventRepository;
import com.sentinel.common.events.AlertRaisedEvent;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns an {@link AlertRaisedEvent} into an alert row exactly once.
 * <p>
 * Kafka guarantees at-least-once delivery, so the same message can arrive twice (consumer crash
 * before the offset commit, rebalance, retry). Both inserts below happen in ONE database
 * transaction: if the alert insert fails, the processed_event claim rolls back too, so a retry
 * starts clean. If the claim finds the id already present, the event is a duplicate and we stop.
 */
@Service
public class AlertIngestService {

    private static final Logger log = LoggerFactory.getLogger(AlertIngestService.class);

    private final ProcessedEventRepository processed;
    private final AlertRepository alerts;
    private final JsonMapper mapper;

    public AlertIngestService(ProcessedEventRepository processed, AlertRepository alerts, JsonMapper mapper) {
        this.processed = processed;
        this.alerts = alerts;
        this.mapper = mapper;
    }

    /** @return true if a new alert was created, false if this event was already processed */
    @Transactional
    public boolean ingest(AlertRaisedEvent event) {
        if (processed.claim(event.eventId()) == 0) {
            log.info("Duplicate alert event {} for alert {}, skipping", event.eventId(), event.alertId());
            return false;
        }
        String evidence = mapper.writeValueAsString(Map.of("evidenceEventIds", event.evidenceEventIds()));
        alerts.insertIfAbsent(event.alertId(), event.ruleType().name(), event.severity().name(),
                event.accountId(), event.symbol(), event.summary(),
                event.riskScore() == null ? null : event.riskScore().shortValue(),
                evidence, event.raisedAt());
        log.info("Created alert {} ({} on {}/{})", event.alertId(), event.ruleType(), event.accountId(), event.symbol());
        return true;
    }
}
