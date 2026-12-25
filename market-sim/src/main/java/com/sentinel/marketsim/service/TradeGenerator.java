package com.sentinel.marketsim.service;

import com.sentinel.marketsim.model.SimProperties;
import com.sentinel.common.events.ExecutionEvent;
import com.sentinel.common.events.OrderAction;
import com.sentinel.common.events.OrderEvent;
import com.sentinel.common.events.PriceTick;
import com.sentinel.common.events.Side;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Produces a believable, low-abuse stream of market events. No Kafka in here, so it is trivial to
 * unit test: same seed in, same events out.
 *
 * <p>Life of an order: NEW is emitted and remembered as "open". On a later call the order is
 * either cancelled (probability {@code cancelProbability}) or filled against a random other
 * account. Because the cancel probability is 0.3 by default, an account sees roughly 0.4 cancels
 * per fill, far below the Excessive Cancels threshold of 10, so baseline traffic raises no alerts.
 *
 * <p>Not thread safe: it is driven by the single simulation thread.
 */
public class TradeGenerator {

    /** Cap on remembered open orders so a long run cannot grow memory without bound. */
    private static final int MAX_OPEN_ORDERS = 500;

    private final SimProperties props;
    private final Clock clock;
    private final Random random;
    private final String runId;
    private long sequence;
    private final List<String> accountIds;
    private final Map<String, BigDecimal> midPrices = new HashMap<>();
    /** Insertion ordered so the oldest open order is resolved first. */
    private final Map<String, OrderEvent> openOrders = new LinkedHashMap<>();

    /** Normal use: every generator (every app start) gets a fresh random run id. */
    public TradeGenerator(SimProperties props, Clock clock) {
        this(props, clock, UUID.randomUUID().toString());
    }

    /**
     * @param runId identifies this run; mixed into every eventId. Tests pass a fixed value to get
     *              fully reproducible ids, production passes a fresh one per start.
     */
    public TradeGenerator(SimProperties props, Clock clock, String runId) {
        this.props = props;
        this.clock = clock;
        this.runId = runId;
        this.random = new Random(props.seed());
        this.accountIds = new ArrayList<>();
        for (int i = 1; i <= props.accounts(); i++) {
            accountIds.add(String.format("ACC-%03d", i));
        }
        for (String symbol : props.symbols()) {
            midPrices.put(symbol, BigDecimal.valueOf(50 + random.nextInt(450)).setScale(2, RoundingMode.HALF_EVEN));
        }
    }

    /** Generates the next event to publish. */
    public Next next() {
        double roll = random.nextDouble();
        if (roll < 0.10) {
            return Next.price(nextPriceTick());
        }
        if (!openOrders.isEmpty() && (roll < 0.55 || openOrders.size() >= MAX_OPEN_ORDERS)) {
            return resolveOldestOpenOrder();
        }
        return Next.order(newOrder());
    }

    /** A next event: exactly one of the three fields is set. */
    public record Next(OrderEvent order, ExecutionEvent execution, PriceTick price) {
        static Next order(OrderEvent e) { return new Next(e, null, null); }
        static Next execution(ExecutionEvent e) { return new Next(null, e, null); }
        static Next price(PriceTick e) { return new Next(null, null, e); }
    }

    private PriceTick nextPriceTick() {
        String symbol = randomSymbol();
        // Random walk: move the mid by up to +-0.2% each tick, never below 1.00.
        BigDecimal drift = BigDecimal.valueOf((random.nextDouble() - 0.5) * 0.004);
        BigDecimal mid = midPrices.get(symbol).multiply(BigDecimal.ONE.add(drift))
                .max(BigDecimal.ONE).setScale(2, RoundingMode.HALF_EVEN);
        midPrices.put(symbol, mid);
        BigDecimal halfSpread = new BigDecimal("0.01");
        return new PriceTick(id(), symbol, mid.subtract(halfSpread), mid.add(halfSpread), clock.instant());
    }

    private OrderEvent newOrder() {
        String symbol = randomSymbol();
        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
        // Rest within +-0.5% of the mid price.
        BigDecimal offset = BigDecimal.valueOf((random.nextDouble() - 0.5) * 0.01);
        BigDecimal price = midPrices.get(symbol).multiply(BigDecimal.ONE.add(offset))
                .max(BigDecimal.ONE).setScale(2, RoundingMode.HALF_EVEN);
        long quantity = 100L * (1 + random.nextInt(10)); // 100..1000 in lots of 100
        OrderEvent order = new OrderEvent(id(), "ORD-" + id(), randomAccount(), symbol, side,
                OrderAction.NEW, price, quantity, clock.instant());
        openOrders.put(order.orderId(), order);
        return order;
    }

    private Next resolveOldestOpenOrder() {
        var it = openOrders.values().iterator();
        OrderEvent open = it.next();
        it.remove();
        if (random.nextDouble() < props.cancelProbability()) {
            // Same orderId, accountId, price and quantity: a CANCEL refers back to its order.
            return Next.order(new OrderEvent(id(), open.orderId(), open.accountId(), open.symbol(), open.side(),
                    OrderAction.CANCEL, open.price(), open.quantity(), clock.instant()));
        }
        String counterparty;
        do {
            counterparty = randomAccount();
        } while (counterparty.equals(open.accountId()));
        return Next.execution(new ExecutionEvent(id(), "EXE-" + id(), open.orderId(), open.accountId(), counterparty,
                open.symbol(), open.side(), open.price(), open.quantity(), clock.instant()));
    }

    private String randomAccount() {
        return accountIds.get(random.nextInt(accountIds.size()));
    }

    private String randomSymbol() {
        return props.symbols().get(random.nextInt(props.symbols().size()));
    }

    /**
     * Unique event id = f(runId, sequence). It is deliberately NOT drawn from the seeded Random:
     * the seed makes the market behaviour repeatable, the runId keeps ids unique across restarts
     * (ingest-service dedupes on eventId, so a repeated id would be silently dropped). The id is
     * created once per event, so a Kafka retry of that event re-sends the same id.
     */
    private String id() {
        return UUID.nameUUIDFromBytes((runId + ":" + sequence++).getBytes(StandardCharsets.UTF_8)).toString();
    }
}
