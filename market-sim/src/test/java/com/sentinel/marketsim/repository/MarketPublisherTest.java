package com.sentinel.marketsim.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sentinel.common.events.ExecutionEvent;
import com.sentinel.common.events.OrderAction;
import com.sentinel.common.events.OrderEvent;
import com.sentinel.common.events.PriceTick;
import com.sentinel.common.events.Side;
import com.sentinel.common.kafka.Headers;
import com.sentinel.common.kafka.Topics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import tools.jackson.databind.json.JsonMapper;

class MarketPublisherTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final MarketPublisher publisher = new MarketPublisher(kafka, mapper, metrics);

    @BeforeEach
    void ackEverything() {
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
    }

    @SuppressWarnings("unchecked")
    private ProducerRecord<String, String> sent() {
        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(captor.capture());
        return captor.getValue();
    }

    private static String header(ProducerRecord<String, String> r, String name) {
        return new String(r.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }

    @Test
    void ordersGoToOrdersTopicKeyedByAccountWithHeaders() {
        var order = new OrderEvent("e1", "o1", "ACC-001", "AAPL", Side.BUY, OrderAction.NEW,
                new BigDecimal("101.50"), 300, NOW);
        publisher.publish(order, "corr-1");

        var record = sent();
        assertThat(record.topic()).isEqualTo(Topics.ORDERS);
        assertThat(record.key()).isEqualTo("ACC-001");
        assertThat(header(record, Headers.CORRELATION_ID)).isEqualTo("corr-1");
        assertThat(header(record, Headers.EVENT_TYPE)).isEqualTo("OrderEvent");
        // The payload round-trips back to the same record (this is what ingest-service will parse).
        assertThat(mapper.readValue(record.value(), OrderEvent.class)).isEqualTo(order);
        assertThat(metrics.counter("sim.events.sent", "topic", Topics.ORDERS).count()).isEqualTo(1.0);
    }

    @Test
    void executionsGoToExecutionsTopicKeyedByAccount() {
        var exec = new ExecutionEvent("e2", "x1", "o1", "ACC-002", "ACC-003", "MSFT", Side.SELL,
                new BigDecimal("99.10"), 100, NOW);
        publisher.publish(exec, "corr-2");

        var record = sent();
        assertThat(record.topic()).isEqualTo(Topics.EXECUTIONS);
        assertThat(record.key()).isEqualTo("ACC-002");
        assertThat(mapper.readValue(record.value(), ExecutionEvent.class)).isEqualTo(exec);
    }

    @Test
    void pricesGoToPricesTopicKeyedBySymbol() {
        var tick = new PriceTick("e3", "GOOG", new BigDecimal("150.00"), new BigDecimal("150.02"), NOW);
        publisher.publish(tick, "corr-3");

        var record = sent();
        assertThat(record.topic()).isEqualTo(Topics.PRICES);
        assertThat(record.key()).isEqualTo("GOOG");
        assertThat(mapper.readValue(record.value(), PriceTick.class)).isEqualTo(tick);
    }

    @Test
    void failedSendIsCountedNotThrown() {
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
        var tick = new PriceTick("e4", "GOOG", new BigDecimal("150.00"), new BigDecimal("150.02"), NOW);

        publisher.publish(tick, "corr-4"); // must not throw

        assertThat(metrics.counter("sim.events.failed", "topic", Topics.PRICES).count()).isEqualTo(1.0);
    }
}
