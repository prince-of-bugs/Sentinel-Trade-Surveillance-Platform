package com.sentinel.marketsim.service;

import com.sentinel.marketsim.model.SimProperties;
import static org.assertj.core.api.Assertions.assertThat;

import com.sentinel.common.events.OrderAction;
import com.sentinel.common.events.OrderEvent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TradeGeneratorTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    private static SimProperties props(long seed, double cancelProbability) {
        return new SimProperties(true, 20, 10, List.of("AAPL", "MSFT"), cancelProbability, seed);
    }

    private static List<TradeGenerator.Next> generate(SimProperties props, int count) {
        var generator = new TradeGenerator(props, CLOCK, "test-run");
        var out = new ArrayList<TradeGenerator.Next>();
        for (int i = 0; i < count; i++) {
            out.add(generator.next());
        }
        return out;
    }

    @Test
    void sameSeedGivesSameStream() {
        assertThat(generate(props(7, 0.3), 200)).isEqualTo(generate(props(7, 0.3), 200));
    }

    @Test
    void producesAllThreeEventTypesWithValidFields() {
        var events = generate(props(1, 0.3), 2000);
        assertThat(events).anyMatch(n -> n.order() != null);
        assertThat(events).anyMatch(n -> n.execution() != null);
        assertThat(events).anyMatch(n -> n.price() != null);
        // Record constructors validate, so reaching here means every event was valid. Also exactly one set:
        assertThat(events).allSatisfy(n ->
                assertThat(new Object[] {n.order(), n.execution(), n.price()}).containsOnlyOnce(
                        n.order() != null ? n.order() : n.execution() != null ? n.execution() : n.price()));
    }

    @Test
    void everyEventIdIsUnique() {
        Set<String> ids = new HashSet<>();
        for (var n : generate(props(3, 0.3), 2000)) {
            String id = n.order() != null ? n.order().eventId()
                    : n.execution() != null ? n.execution().eventId() : n.price().eventId();
            assertThat(ids.add(id)).as("duplicate eventId %s", id).isTrue();
        }
    }

    @Test
    void cancelsMatchTheirOriginalOrderAndEveryOrderResolvesAtMostOnce() {
        Map<String, OrderEvent> newOrders = new HashMap<>();
        Set<String> resolved = new HashSet<>();
        for (var n : generate(props(5, 0.5), 3000)) {
            if (n.order() != null && n.order().action() == OrderAction.NEW) {
                newOrders.put(n.order().orderId(), n.order());
            } else if (n.order() != null) { // CANCEL
                var original = newOrders.get(n.order().orderId());
                assertThat(original).as("cancel without a NEW order").isNotNull();
                assertThat(n.order().accountId()).isEqualTo(original.accountId());
                assertThat(n.order().price()).isEqualByComparingTo(original.price());
                assertThat(n.order().quantity()).isEqualTo(original.quantity());
                assertThat(resolved.add(n.order().orderId())).isTrue();
            } else if (n.execution() != null) {
                assertThat(newOrders).containsKey(n.execution().orderId());
                assertThat(n.execution().isSelfTrade()).isFalse();
                assertThat(resolved.add(n.execution().orderId())).isTrue();
            }
        }
    }

    @Test
    void zeroCancelProbabilityNeverCancels() {
        assertThat(generate(props(9, 0.0), 2000))
                .noneMatch(n -> n.order() != null && n.order().isCancel());
    }

    @Test
    void baselineStaysFarBelowTheExcessiveCancelsThreshold() {
        long cancels = generate(props(11, 0.30), 5000).stream()
                .filter(n -> n.order() != null && n.order().isCancel()).count();
        long fills = generate(props(11, 0.30), 5000).stream().filter(n -> n.execution() != null).count();
        assertThat((double) cancels / fills).isLessThan(1.0); // rule fires above 10 cancels per fill
    }

    private static String idOf(TradeGenerator.Next n) {
        return n.order() != null ? n.order().eventId()
                : n.execution() != null ? n.execution().eventId() : n.price().eventId();
    }

    @Test
    void sameSeedAfterRestartDoesNotReuseEventIds() {
        // Two app starts with the same seed 42 = two generators with different run ids.
        var props = props(42, 0.3);
        var first = new TradeGenerator(props, CLOCK);
        var second = new TradeGenerator(props, CLOCK);
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            assertThat(ids.add(idOf(first.next()))).isTrue();
        }
        for (int i = 0; i < 1000; i++) {
            assertThat(ids.add(idOf(second.next()))).as("eventId collided across runs").isTrue();
        }
    }

    @Test
    void sameSeedAndRunIdStillReproducesIdenticalIds() {
        var a = new TradeGenerator(props(42, 0.3), CLOCK, "r1");
        var b = new TradeGenerator(props(42, 0.3), CLOCK, "r1");
        for (int i = 0; i < 200; i++) {
            assertThat(a.next()).isEqualTo(b.next());
        }
    }
}
