package com.sentinel.marketsim.model;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Tunable knobs for the simulator, bound from {@code sentinel.sim.*} in application.yml.
 *
 * @param enabled            false stops the background stream (tests and "just give me the API" runs)
 * @param ratePerSecond      total events per second across orders, executions and price ticks
 * @param accounts           number of simulated accounts, named ACC-001, ACC-002, ...
 * @param symbols            instruments to trade
 * @param cancelProbability  chance an open order is cancelled rather than filled
 * @param seed               random seed, so a run can be repeated exactly
 */
@ConfigurationProperties(prefix = "sentinel.sim")
public record SimProperties(
        boolean enabled,
        int ratePerSecond,
        int accounts,
        List<String> symbols,
        double cancelProbability,
        long seed
) {
    public SimProperties {
        if (ratePerSecond < 1) {
            throw new IllegalArgumentException("sentinel.sim.rate-per-second must be >= 1");
        }
        if (accounts < 2) {
            throw new IllegalArgumentException("sentinel.sim.accounts must be >= 2 (fills need a counterparty)");
        }
        if (symbols == null || symbols.isEmpty()) {
            throw new IllegalArgumentException("sentinel.sim.symbols must not be empty");
        }
        if (cancelProbability < 0 || cancelProbability > 1) {
            throw new IllegalArgumentException("sentinel.sim.cancel-probability must be between 0 and 1");
        }
        symbols = List.copyOf(symbols);
    }
}
