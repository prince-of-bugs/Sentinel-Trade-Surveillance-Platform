package com.sentinel.marketsim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.sentinel.common.events.OrderEvent;
import com.sentinel.common.kafka.Headers;
import com.sentinel.common.kafka.Topics;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the real simulator against a real Kafka broker and reads the topics back. Skipped when Docker
 * isn't available; CI always has it.
 */
@SpringBootTest(properties = {"sentinel.sim.rate-per-second=100", "sentinel.sim.seed=42"})
@Testcontainers(disabledWithoutDocker = true)
class MarketSimKafkaIntegrationTest {

    @Container
    @ServiceConnection
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0");

    /** Production topics come from create-topics.sh; here Boot's KafkaAdmin creates them on startup. */
    @TestConfiguration
    static class TestTopics {
        @Bean NewTopic orders() { return new NewTopic(Topics.ORDERS, 6, (short) 1); }
        @Bean NewTopic executions() { return new NewTopic(Topics.EXECUTIONS, 6, (short) 1); }
        @Bean NewTopic prices() { return new NewTopic(Topics.PRICES, 3, (short) 1); }
    }

    @Autowired
    JsonMapper mapper;

    @Test
    void simulatorPublishesKeyedEventsWithHeadersToAllThreeTopics() {
        var records = new ArrayList<ConsumerRecord<String, String>>();
        try (var consumer = consumer()) {
            consumer.subscribe(List.of(Topics.ORDERS, Topics.EXECUTIONS, Topics.PRICES));
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
                assertThat(records).extracting(ConsumerRecord::topic)
                        .contains(Topics.ORDERS, Topics.EXECUTIONS, Topics.PRICES);
            });
        }

        assertThat(records).allSatisfy(r -> {
            assertThat(r.key()).isNotBlank();
            assertThat(new String(r.headers().lastHeader(Headers.CORRELATION_ID).value(), StandardCharsets.UTF_8))
                    .isNotBlank();
            assertThat(r.headers().lastHeader(Headers.EVENT_TYPE)).isNotNull();
        });
        // Orders: key is the accountId and the JSON parses back into the shared record.
        var order = records.stream().filter(r -> r.topic().equals(Topics.ORDERS)).findFirst().orElseThrow();
        assertThat(mapper.readValue(order.value(), OrderEvent.class).accountId()).isEqualTo(order.key());
        // Same account always lands on the same partition: that is what keying buys us.
        Map<String, Integer> partitionByAccount = new HashMap<>();
        records.stream().filter(r -> r.topic().equals(Topics.ORDERS)).forEach(r ->
                assertThat(partitionByAccount.computeIfAbsent(r.key(), k -> r.partition())).isEqualTo(r.partition()));
    }

    private static KafkaConsumer<String, String> consumer() {
        return new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                new StringDeserializer(), new StringDeserializer());
    }
}
