package com.sentinel.cases.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sentinel.cases.repository.AlertRepository;
import com.sentinel.cases.repository.ProcessedEventRepository;
import com.sentinel.common.events.AlertRaisedEvent;
import com.sentinel.common.events.RuleType;
import com.sentinel.common.events.Severity;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class AlertIngestServiceTest {

    @Mock ProcessedEventRepository processed;
    @Mock AlertRepository alerts;
    @Spy JsonMapper mapper = JsonMapper.builder().build();
    @InjectMocks AlertIngestService service;

    static AlertRaisedEvent event() {
        return new AlertRaisedEvent("evt-1", "alert-1", RuleType.EXCESSIVE_CANCELS, Severity.HIGH, "ACC-1", "AAPL",
                "12 cancels per fill", List.of("e1", "e2"), 80, Instant.parse("2026-01-01T10:00:00Z"));
    }

    @Test
    void firstDeliveryCreatesTheAlertWithJsonEvidence() {
        when(processed.claim("evt-1")).thenReturn(1);

        assertThat(service.ingest(event())).isTrue();

        verify(alerts).insertIfAbsent("alert-1", "EXCESSIVE_CANCELS", "HIGH", "ACC-1", "AAPL",
                "12 cancels per fill", (short) 80, "{\"evidenceEventIds\":[\"e1\",\"e2\"]}",
                Instant.parse("2026-01-01T10:00:00Z"));
    }

    @Test
    void redeliveredEventIsANoOp() {
        when(processed.claim("evt-1")).thenReturn(0);

        assertThat(service.ingest(event())).isFalse();

        verifyNoInteractions(alerts);
    }

    @Test
    void missingRiskScoreIsStoredAsNull() {
        when(processed.claim(anyString())).thenReturn(1);
        var unscored = new AlertRaisedEvent("evt-2", "alert-2", RuleType.SPOOFING, Severity.LOW, "ACC-2", "MSFT",
                "spoof", List.of("e9"), null, Instant.parse("2026-01-01T10:00:00Z"));

        service.ingest(unscored);

        verify(alerts).insertIfAbsent(anyString(), anyString(), anyString(), anyString(), anyString(), anyString(),
                org.mockito.ArgumentMatchers.isNull(), anyString(), any());
    }
}
