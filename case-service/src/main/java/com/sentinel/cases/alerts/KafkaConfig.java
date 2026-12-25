package com.sentinel.cases.alerts;

import com.sentinel.common.kafka.Topics;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

@Configuration
public class KafkaConfig {

    /**
     * Boot wires this into the listener container. A failing record is retried in place (the consumer
     * pauses on that partition) with exponential backoff, then published to {@code alerts.dlt} with
     * its original key, payload and headers (correlation id included) plus {@code kafka_dlt-*}
     * headers describing the failure. Unreadable payloads skip the retries.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template,
                                          @Value("${sentinel.consumer.retry-initial-ms:500}") long initialMs,
                                          @Value("${sentinel.consumer.retry-max-attempts:3}") int maxAttempts) {
        // alerts.dlt has one partition; -1 lets the producer pick it.
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (rec, ex) -> new TopicPartition(Topics.ALERTS_DLT, -1));
        var backOff = new ExponentialBackOff(initialMs, 2.0);
        backOff.setMaxAttempts(maxAttempts);
        var handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(InvalidAlertException.class);
        return handler;
    }
}
