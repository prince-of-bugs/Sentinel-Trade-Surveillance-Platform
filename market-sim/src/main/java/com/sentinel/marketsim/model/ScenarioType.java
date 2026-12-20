package com.sentinel.marketsim.model;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** Abuse patterns market-sim will be able to inject. One per surveillance rule. */
public enum ScenarioType {
    EXCESSIVE_CANCELS,
    SPOOFING,
    LAYERING,
    WASH_TRADING;

    /** Accepts "spoofing", "wash-trading", "WASH_TRADING"... so URLs can stay friendly. */
    public static Optional<ScenarioType> parse(String text) {
        String normalized = text.trim().replace('-', '_').toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(t -> t.name().equals(normalized)).findFirst();
    }
}
