package com.sentinel.marketsim.service;

import com.sentinel.marketsim.repository.MarketPublisher;
import com.sentinel.marketsim.model.SimProperties;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Drives the stream: a single background thread wakes every {@value #TICK_MILLIS} ms and publishes
 * its share of {@code rate-per-second} events. One thread is plenty (the Kafka producer batches and
 * sends on its own I/O thread), and one thread keeps the generator's order trivially deterministic.
 *
 * <p>Starts and stops with the Spring context ({@link SmartLifecycle}), so shutdown drains cleanly:
 * stop the ticker first, then Spring closes the Kafka producer, which flushes pending records.
 */
@Component
public class SimulationRunner implements SmartLifecycle {

    static final int TICK_MILLIS = 100;
    private static final Logger log = LoggerFactory.getLogger(SimulationRunner.class);

    private final SimProperties props;
    private final TradeGenerator generator;
    private final MarketPublisher publisher;
    private ScheduledExecutorService executor;
    private double carry; // fractional events left over from the previous tick

    public SimulationRunner(SimProperties props, MarketPublisher publisher) {
        this.props = props;
        this.generator = new TradeGenerator(props, Clock.systemUTC());
        this.publisher = publisher;
    }

    @Override
    public synchronized void start() {
        if (!props.enabled() || executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "market-sim"));
        // Fixed rate: ticks are scheduled on the clock, not "N ms after the last one finished".
        executor.scheduleAtFixedRate(this::tick, 0, TICK_MILLIS, TimeUnit.MILLISECONDS);
        log.info("Simulation started: {} events/s, {} accounts, symbols {}",
                props.ratePerSecond(), props.accounts(), props.symbols());
    }

    @Override
    public synchronized void stop() {
        if (executor == null) {
            return;
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        executor = null;
        log.info("Simulation stopped");
    }

    @Override
    public synchronized boolean isRunning() {
        return executor != null;
    }

    /** Publishes this tick's batch. Package-private so tests can call it without the scheduler. */
    void tick() {
        // One correlation id per batch: grep it to follow these events through every service.
        String correlationId = UUID.randomUUID().toString();
        MDC.put("correlationId", correlationId);
        try {
            carry += props.ratePerSecond() * (TICK_MILLIS / 1000.0);
            int count = (int) carry;
            carry -= count;
            for (int i = 0; i < count; i++) {
                var next = generator.next();
                if (next.order() != null) {
                    publisher.publish(next.order(), correlationId);
                } else if (next.execution() != null) {
                    publisher.publish(next.execution(), correlationId);
                } else {
                    publisher.publish(next.price(), correlationId);
                }
            }
        } catch (RuntimeException e) {
            // An uncaught exception would cancel all future ticks of a scheduled task. Log and carry on.
            log.error("Tick failed", e);
        } finally {
            MDC.remove("correlationId");
        }
    }
}
