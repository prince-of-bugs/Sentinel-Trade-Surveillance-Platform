package com.sentinel.cases.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sentinel.common.kafka.Headers;
import com.sentinel.common.kafka.Topics;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * End to end against real Kafka and PostgreSQL (Flyway runs the real migration). Skipped when Docker
 * isn't available; CI always has it.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class AlertPipelineIntegrationTest {

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    /** Production topics come from create-topics.sh; here Boot's KafkaAdmin creates them on startup. */
    @TestConfiguration
    static class TestTopics {
        @Bean NewTopic alerts() { return new NewTopic(Topics.ALERTS_RAISED, 3, (short) 1); }
        @Bean NewTopic dlt() { return new NewTopic(Topics.ALERTS_DLT, 1, (short) 1); }
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcTemplate jdbc;

    static String alertJson(String eventId, String alertId) {
        return """
                {"eventId":"%s","alertId":"%s","ruleType":"EXCESSIVE_CANCELS","severity":"HIGH",
                 "accountId":"ACC-1","symbol":"AAPL","summary":"12 cancels per fill","evidenceEventIds":["e1","e2"],
                 "riskScore":70,"raisedAt":"2026-01-01T10:00:00Z"}
                """.formatted(eventId, alertId);
    }

    private int alertCount(String alertId) {
        return jdbc.queryForObject("SELECT count(*) FROM alert WHERE id = ?", Integer.class, alertId);
    }

    @Test
    void alertIsStoredWithJsonEvidence() {
        String alertId = "alert-" + UUID.randomUUID();
        var rec = new ProducerRecord<>(Topics.ALERTS_RAISED, alertId, alertJson("evt-" + UUID.randomUUID(), alertId));
        rec.headers().add(Headers.CORRELATION_ID, "corr-it-1".getBytes(StandardCharsets.UTF_8));
        kafka.send(rec).join();

        await().atMost(Duration.ofSeconds(30)).until(() -> alertCount(alertId) == 1);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT rule_type, severity, risk_score, status, evidence::text AS evidence FROM alert WHERE id = ?",
                alertId);
        assertThat(row.get("rule_type")).isEqualTo("EXCESSIVE_CANCELS");
        assertThat(row.get("status")).isEqualTo("OPEN");
        assertThat(((Number) row.get("risk_score")).intValue()).isEqualTo(70);
        assertThat(row.get("evidence").toString()).contains("evidenceEventIds").contains("e1");
    }

    @Test
    void duplicateDeliveryCreatesExactlyOneAlert() {
        String alertId = "alert-" + UUID.randomUUID();
        String eventId = "evt-" + UUID.randomUUID();
        String json = alertJson(eventId, alertId);
        // Same key so both copies and the marker land in one partition, in order.
        kafka.send(Topics.ALERTS_RAISED, alertId, json).join();
        kafka.send(Topics.ALERTS_RAISED, alertId, json).join();
        // A marker with the same key lands after both copies in the same partition: once it is stored,
        // the duplicate has certainly been consumed too.
        kafka.send(Topics.ALERTS_RAISED, alertId, alertJson("evt-" + UUID.randomUUID(), alertId + "-after")).join();
        await().atMost(Duration.ofSeconds(30)).until(() -> alertCount(alertId + "-after") == 1);

        assertThat(alertCount(alertId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_event WHERE event_id = ?", Integer.class,
                eventId)).isEqualTo(1);
    }

    @Test
    void poisonMessageGoesToDltAndDoesNotBlockTheNextAlert() {
        String garbage = "{garbage-" + UUID.randomUUID();
        var bad = new ProducerRecord<>(Topics.ALERTS_RAISED, "poison-key", garbage);
        bad.headers().add(Headers.CORRELATION_ID, "corr-poison".getBytes(StandardCharsets.UTF_8));
        kafka.send(bad).join();

        ConsumerRecord<String, String> dead = awaitRecord(Topics.ALERTS_DLT, garbage::equals);
        assertThat(dead.key()).isEqualTo("poison-key");
        assertThat(new String(dead.headers().lastHeader("kafka_dlt-original-topic").value(), StandardCharsets.UTF_8))
                .isEqualTo(Topics.ALERTS_RAISED);
        assertThat(new String(dead.headers().lastHeader(Headers.CORRELATION_ID).value(), StandardCharsets.UTF_8))
                .isEqualTo("corr-poison");

        String alertId = "alert-" + UUID.randomUUID();
        kafka.send(Topics.ALERTS_RAISED, "poison-key", alertJson("evt-" + UUID.randomUUID(), alertId)).join();
        await().atMost(Duration.ofSeconds(30)).until(() -> alertCount(alertId) == 1);
    }

    private static ConsumerRecord<String, String> awaitRecord(String topic, Predicate<String> matches) {
        Map<String, Object> props = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (var consumer = new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (r.value() != null && matches.test(r.value())) {
                        found.add(r);
                    }
                });
                return !found.isEmpty();
            });
            return found.getFirst();
        }
    }
}
