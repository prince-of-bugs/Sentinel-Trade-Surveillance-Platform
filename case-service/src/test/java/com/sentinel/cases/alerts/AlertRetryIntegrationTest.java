package com.sentinel.cases.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.sentinel.common.events.AlertRaisedEvent;
import com.sentinel.common.kafka.Headers;
import com.sentinel.common.kafka.Topics;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Failure-handling tests for the alerts.raised consumer, against real Kafka and PostgreSQL.
 * <p>
 * The service is wrapped in a Mockito spy so we can make a <em>valid</em> message fail on demand
 * (simulating, say, a database blip). That is different from a malformed payload, which is covered in
 * {@link AlertPipelineIntegrationTest} and skips retries entirely.
 */
@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class AlertRetryIntegrationTest {

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @TestConfiguration
    static class TestTopics {
        @Bean NewTopic alerts() { return new NewTopic(Topics.ALERTS_RAISED, 3, (short) 1); }
        @Bean NewTopic dlt() { return new NewTopic(Topics.ALERTS_DLT, 1, (short) 1); }
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean AlertIngestService service;

    /** How many times each eventId reached the service, and how many of those attempts should fail. */
    private final Map<String, AtomicInteger> attempts = new ConcurrentHashMap<>();

    @BeforeEach
    void resetCounters() {
        attempts.clear();
    }

    /** Fails the first {@code failures} attempts for {@code eventId}; later attempts run the real code. */
    private void failFirst(String eventId, int failures) {
        doAnswer(inv -> {
            AlertRaisedEvent event = inv.getArgument(0);
            int n = attempts.computeIfAbsent(event.eventId(), k -> new AtomicInteger()).incrementAndGet();
            if (event.eventId().equals(eventId) && n <= failures) {
                throw new IllegalStateException("simulated transient failure #" + n);
            }
            return inv.callRealMethod();
        }).when(service).ingest(any());
    }

    private int attemptsFor(String eventId) {
        AtomicInteger n = attempts.get(eventId);
        return n == null ? 0 : n.get();
    }

    private int alertCount(String alertId) {
        return jdbc.queryForObject("SELECT count(*) FROM alert WHERE id = ?", Integer.class, alertId);
    }

    @Test
    void messageThatFailsOnceIsRetriedAndProcessedExactlyOnce() {
        String alertId = "alert-" + UUID.randomUUID();
        String eventId = "evt-" + UUID.randomUUID();
        failFirst(eventId, 1);

        kafka.send(Topics.ALERTS_RAISED, alertId, AlertPipelineIntegrationTest.alertJson(eventId, alertId)).join();

        await().atMost(Duration.ofSeconds(30)).until(() -> alertCount(alertId) == 1);
        assertThat(attemptsFor(eventId)).as("1 failed attempt + 1 successful retry").isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_event WHERE event_id = ?", Integer.class,
                eventId)).isEqualTo(1);
        // The failed first attempt rolled back with its transaction, so nothing leaked into the DLT.
        assertThat(dltRecordsFor(alertId)).isEmpty();
    }

    @Test
    void messageThatKeepsFailingGoesToDltAfterThreeRetriesWithItsOriginalKey() {
        String alertId = "alert-" + UUID.randomUUID();
        String eventId = "evt-" + UUID.randomUUID();
        String json = AlertPipelineIntegrationTest.alertJson(eventId, alertId);
        failFirst(eventId, Integer.MAX_VALUE);

        var rec = new ProducerRecord<>(Topics.ALERTS_RAISED, alertId, json);
        rec.headers().add(Headers.CORRELATION_ID, "corr-retry".getBytes(StandardCharsets.UTF_8));
        kafka.send(rec).join();

        ConsumerRecord<String, String> dead = awaitRecord(Topics.ALERTS_DLT, json::equals);
        assertThat(dead.key()).isEqualTo(alertId);
        assertThat(header(dead, "kafka_dlt-original-topic")).isEqualTo(Topics.ALERTS_RAISED);
        assertThat(header(dead, Headers.CORRELATION_ID)).isEqualTo("corr-retry");
        assertThat(header(dead, "kafka_dlt-exception-message")).contains("simulated transient failure");

        // 1 first delivery + 3 retries; the DLT publish only happens once the retries are used up.
        assertThat(attemptsFor(eventId)).isEqualTo(4);
        assertThat(alertCount(alertId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_event WHERE event_id = ?", Integer.class,
                eventId)).as("claim rolled back with the failed transaction").isZero();

        // The poison message must not block the partition: a healthy alert with the same key still lands.
        String nextAlert = "alert-" + UUID.randomUUID();
        kafka.send(Topics.ALERTS_RAISED, alertId,
                AlertPipelineIntegrationTest.alertJson("evt-" + UUID.randomUUID(), nextAlert)).join();
        await().atMost(Duration.ofSeconds(30)).until(() -> alertCount(nextAlert) == 1);
    }

    private static String header(ConsumerRecord<?, ?> rec, String name) {
        return new String(rec.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }

    private static List<ConsumerRecord<String, String>> dltRecordsFor(String alertId) {
        return pollAll(Topics.ALERTS_DLT, v -> v.contains(alertId), Duration.ofSeconds(2));
    }

    private static ConsumerRecord<String, String> awaitRecord(String topic, Predicate<String> matches) {
        try (var consumer = consumer(topic)) {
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

    private static List<ConsumerRecord<String, String>> pollAll(String topic, Predicate<String> matches,
                                                                Duration window) {
        try (var consumer = consumer(topic)) {
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            long end = System.nanoTime() + window.toNanos();
            while (System.nanoTime() < end) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (r.value() != null && matches.test(r.value())) {
                        found.add(r);
                    }
                });
            }
            return found;
        }
    }

    private static KafkaConsumer<String, String> consumer(String topic) {
        var consumer = new KafkaConsumer<>(Map.<String, Object>of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                new StringDeserializer(), new StringDeserializer());
        consumer.subscribe(List.of(topic));
        return consumer;
    }
}
