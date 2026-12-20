package com.sentinel.marketsim.repository;

import com.sentinel.common.events.ExecutionEvent;
import com.sentinel.common.events.OrderEvent;
import com.sentinel.common.events.PriceTick;
import com.sentinel.common.kafka.Headers;
import com.sentinel.common.kafka.Topics;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The only class that talks to Kafka. Each method picks the topic and the partition key:
 *
 * <ul>
 *   <li>orders and executions are keyed by {@code accountId}: Kafka hashes the key to choose a
 *       partition, so every event for one account lands on the same partition and is read back in
 *       the order it was written. The surveillance rules depend on that ("cancelled within 10s of
 *       the order" is meaningless if the cancel can overtake the order).
 *   <li>prices are keyed by {@code symbol} so each instrument's quotes stay in order.
 * </ul>
 *
 * Every record carries the correlation id and event type as headers (see {@link Headers}).
 */
@Component
public class MarketPublisher {

    private static final Logger log = LoggerFactory.getLogger(MarketPublisher.class);

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper mapper;
    private final MeterRegistry metrics;

    public MarketPublisher(KafkaTemplate<String, String> kafka, JsonMapper mapper, MeterRegistry metrics) {
        this.kafka = kafka;
        this.mapper = mapper;
        this.metrics = metrics;
    }

    public CompletableFuture<SendResult<String, String>> publish(OrderEvent e, String correlationId) {
        return send(Topics.ORDERS, e.accountId(), e, correlationId);
    }

    public CompletableFuture<SendResult<String, String>> publish(ExecutionEvent e, String correlationId) {
        return send(Topics.EXECUTIONS, e.accountId(), e, correlationId);
    }

    public CompletableFuture<SendResult<String, String>> publish(PriceTick e, String correlationId) {
        return send(Topics.PRICES, e.symbol(), e, correlationId);
    }

    private CompletableFuture<SendResult<String, String>> send(
            String topic, String key, Record event, String correlationId) {
        var record = new ProducerRecord<>(topic, key, mapper.writeValueAsString(event));
        record.headers().add(Headers.CORRELATION_ID, correlationId.getBytes(StandardCharsets.UTF_8));
        record.headers().add(Headers.EVENT_TYPE, event.getClass().getSimpleName().getBytes(StandardCharsets.UTF_8));
        // send() is asynchronous: it queues the record and returns. The callback runs when the broker
        // acks it (or when the producer gives up after delivery.timeout.ms).
        return kafka.send(record).whenComplete((result, error) -> {
            if (error != null) {
                metrics.counter("sim.events.failed", "topic", topic).increment();
                log.error("Failed to publish to {} key={}: {}", topic, key, error.toString());
            } else {
                metrics.counter("sim.events.sent", "topic", topic).increment();
            }
        });
    }
}
