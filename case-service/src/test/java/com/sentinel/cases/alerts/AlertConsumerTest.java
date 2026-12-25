package com.sentinel.cases.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sentinel.common.events.AlertRaisedEvent;
import com.sentinel.common.events.RuleType;
import com.sentinel.common.kafka.Headers;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AlertConsumerTest {

    static final String VALID = """
            {"eventId":"evt-1","alertId":"alert-1","ruleType":"WASH_TRADING","severity":"CRITICAL",
             "accountId":"ACC-1","symbol":"AAPL","summary":"wash","evidenceEventIds":["e1"],
             "riskScore":55,"raisedAt":"2026-01-01T10:00:00Z"}
            """;

    final AlertConsumer consumer = new AlertConsumer(null, JsonMapper.builder().build());

    static ConsumerRecord<String, String> rec(String value) {
        return new ConsumerRecord<>("alerts.raised", 0, 0L, "alert-1", value);
    }

    @Test
    void parsesAValidAlert() {
        AlertRaisedEvent e = consumer.parse(rec(VALID));
        assertThat(e.alertId()).isEqualTo("alert-1");
        assertThat(e.ruleType()).isEqualTo(RuleType.WASH_TRADING);
    }

    @Test
    void garbageIsInvalidNotRetryable() {
        assertThatThrownBy(() -> consumer.parse(rec("{garbage")))
                .isInstanceOf(InvalidAlertException.class);
    }

    @Test
    void failedValidationIsInvalid() {
        // No evidence events: the record's constructor rejects it.
        String noEvidence = VALID.replace("[\"e1\"]", "[]");
        assertThatThrownBy(() -> consumer.parse(rec(noEvidence)))
                .isInstanceOf(InvalidAlertException.class);
    }

    @Test
    void usesProducerCorrelationIdOrGeneratesOne() {
        var withHeader = rec(VALID);
        withHeader.headers().add(Headers.CORRELATION_ID, "corr-7".getBytes(StandardCharsets.UTF_8));
        assertThat(AlertConsumer.correlationId(withHeader)).isEqualTo("corr-7");
        assertThat(AlertConsumer.correlationId(rec(VALID))).isNotBlank();
    }
}
