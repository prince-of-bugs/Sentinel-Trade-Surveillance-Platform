package com.sentinel.cases.alerts;

import com.sentinel.common.events.AlertRaisedEvent;
import com.sentinel.common.kafka.Headers;
import com.sentinel.common.kafka.Topics;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code alerts.raised}. The offset is committed only after {@link AlertIngestService}
 * commits its transaction, so a crash means redelivery (handled by processed_event), not loss.
 * Failures are handled by the error handler in {@link KafkaConfig}: retry with backoff, then
 * {@code alerts.dlt}.
 */
@Component
public class AlertConsumer {

    private static final Logger log = LoggerFactory.getLogger(AlertConsumer.class);
    static final String MDC_CORRELATION_ID = "correlationId";

    private final AlertIngestService service;
    private final JsonMapper mapper;

    public AlertConsumer(AlertIngestService service, JsonMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @KafkaListener(id = "case-service-alerts", topics = Topics.ALERTS_RAISED)
    public void onAlert(ConsumerRecord<String, String> rec) {
        MDC.put(MDC_CORRELATION_ID, correlationId(rec));
        try {
            service.ingest(parse(rec));
        } finally {
            MDC.remove(MDC_CORRELATION_ID);
        }
    }

    AlertRaisedEvent parse(ConsumerRecord<String, String> rec) {
        try {
            return mapper.readValue(rec.value(), AlertRaisedEvent.class);
        } catch (JacksonException | IllegalArgumentException e) {
            // The record's own validation throws IllegalArgumentException; Jackson may wrap it.
            log.warn("Unreadable alert {}-{}@{}: {}", rec.topic(), rec.partition(), rec.offset(), e.getMessage());
            throw new InvalidAlertException("unreadable alert: " + e.getMessage(), e);
        }
    }

    static String correlationId(ConsumerRecord<?, ?> rec) {
        Header header = rec.headers().lastHeader(Headers.CORRELATION_ID);
        if (header != null && header.value() != null && header.value().length > 0) {
            return new String(header.value(), StandardCharsets.UTF_8);
        }
        return UUID.randomUUID().toString();
    }
}
