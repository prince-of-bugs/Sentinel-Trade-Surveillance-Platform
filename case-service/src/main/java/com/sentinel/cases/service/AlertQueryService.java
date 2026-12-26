package com.sentinel.cases.service;

import com.sentinel.cases.domain.Alert;
import com.sentinel.cases.domain.AlertStatus;
import com.sentinel.cases.repository.AlertRepository;
import com.sentinel.cases.service.ApiExceptions.NotFoundException;
import com.sentinel.common.events.Severity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side for alerts. Alerts are created only by the Kafka consumer, never through the API. */
@Service
@Transactional(readOnly = true)
public class AlertQueryService {

    private final AlertRepository alerts;

    public AlertQueryService(AlertRepository alerts) {
        this.alerts = alerts;
    }

    public Page<Alert> search(AlertStatus status, Severity severity, Pageable pageable) {
        Specification<Alert> spec = Specification.unrestricted();
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status.name()));
        }
        if (severity != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("severity"), severity.name()));
        }
        return alerts.findAll(spec, pageable);
    }

    public Alert get(String id) {
        return alerts.findById(id).orElseThrow(() -> new NotFoundException("Alert " + id + " not found"));
    }
}
