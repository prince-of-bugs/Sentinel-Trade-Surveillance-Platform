package com.sentinel.marketsim.service;

import com.sentinel.marketsim.repository.MarketPublisher;
import com.sentinel.marketsim.model.SimProperties;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sentinel.common.events.ExecutionEvent;
import com.sentinel.common.events.OrderEvent;
import com.sentinel.common.events.PriceTick;
import java.util.List;
import org.junit.jupiter.api.Test;

class SimulationRunnerTest {

    private final MarketPublisher publisher = mock(MarketPublisher.class);

    private SimulationRunner runner(boolean enabled, int rate) {
        return new SimulationRunner(new SimProperties(enabled, rate, 5, List.of("AAPL"), 0.3, 1), publisher);
    }

    private int published() {
        // Count calls across the three overloads.
        int[] n = {0};
        org.mockito.Mockito.mockingDetails(publisher).getInvocations().forEach(i -> n[0]++);
        return n[0];
    }

    @Test
    void tickPublishesRateTimesTickLength() {
        runner(true, 100).tick(); // 100/s * 0.1s = 10 events per tick
        org.assertj.core.api.Assertions.assertThat(published()).isEqualTo(10);
    }

    @Test
    void fractionalRatesCarryOverBetweenTicks() {
        var r = runner(true, 15); // 1.5 events per tick: 1, 2, 1, 2 ...
        r.tick();
        r.tick();
        r.tick();
        r.tick();
        org.assertj.core.api.Assertions.assertThat(published()).isEqualTo(6);
    }

    @Test
    void aFailingPublishDoesNotKillTheSchedule() {
        when(publisher.publish(any(OrderEvent.class), anyString())).thenThrow(new RuntimeException("boom"));
        when(publisher.publish(any(ExecutionEvent.class), anyString())).thenThrow(new RuntimeException("boom"));
        when(publisher.publish(any(PriceTick.class), anyString())).thenThrow(new RuntimeException("boom"));
        var r = runner(true, 100);
        r.tick(); // must not throw
        r.tick();
        verify(publisher, atLeast(2)).publish(any(OrderEvent.class), anyString());
    }

    @Test
    void disabledSimulationNeverStarts() {
        var r = runner(false, 100);
        r.start();
        org.assertj.core.api.Assertions.assertThat(r.isRunning()).isFalse();
        verifyNoInteractions(publisher);
    }

    @Test
    void startAndStopManageTheBackgroundThread() throws Exception {
        var r = runner(true, 100);
        r.start();
        org.assertj.core.api.Assertions.assertThat(r.isRunning()).isTrue();
        Thread.sleep(350);
        r.stop();
        org.assertj.core.api.Assertions.assertThat(r.isRunning()).isFalse();
        int after = published();
        Thread.sleep(250);
        org.assertj.core.api.Assertions.assertThat(published()).as("no publishing after stop").isEqualTo(after);
        org.assertj.core.api.Assertions.assertThat(after).isGreaterThan(0);
    }
}
