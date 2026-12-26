package com.sentinel.cases.service;

import com.sentinel.cases.domain.Alert;
import com.sentinel.cases.domain.AlertStatus;
import com.sentinel.cases.domain.AuditEvent;
import com.sentinel.cases.domain.CaseNote;
import com.sentinel.cases.domain.CaseStatus;
import com.sentinel.cases.domain.InvestigationCase;
import com.sentinel.cases.repository.AlertRepository;
import com.sentinel.cases.repository.AuditEventRepository;
import com.sentinel.cases.repository.CaseNoteRepository;
import com.sentinel.cases.repository.InvestigationCaseRepository;
import com.sentinel.cases.service.ApiExceptions.ConflictException;
import com.sentinel.cases.service.ApiExceptions.InvalidRequestException;
import com.sentinel.cases.service.ApiExceptions.NotFoundException;
import com.sentinel.cases.web.CaseDtos.UpdateCaseRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The case workflow. Every state change, its audit row and the matching alert status update happen in
 * ONE transaction: either all of them are saved or none are.
 */
@Service
public class CaseService {

    /** Allowed moves. Anything not listed (e.g. IN_PROGRESS -> OPEN) is rejected. */
    private static final Map<CaseStatus, Set<CaseStatus>> TRANSITIONS = Map.of(
            CaseStatus.OPEN, Set.of(CaseStatus.IN_PROGRESS, CaseStatus.CLOSED),
            CaseStatus.IN_PROGRESS, Set.of(CaseStatus.CLOSED),
            CaseStatus.CLOSED, Set.of(CaseStatus.IN_PROGRESS));

    private final InvestigationCaseRepository cases;
    private final AlertRepository alerts;
    private final CaseNoteRepository notes;
    private final AuditEventRepository audit;
    private final JsonMapper mapper;

    public CaseService(InvestigationCaseRepository cases, AlertRepository alerts, CaseNoteRepository notes,
                       AuditEventRepository audit, JsonMapper mapper) {
        this.cases = cases;
        this.alerts = alerts;
        this.notes = notes;
        this.audit = audit;
        this.mapper = mapper;
    }

    @Transactional
    public InvestigationCase open(String alertId, Actor actor) {
        Alert alert = alerts.findById(alertId)
                .orElseThrow(() -> new NotFoundException("Alert " + alertId + " not found"));
        if (cases.existsByAlertId(alertId)) {
            throw new ConflictException("CASE_EXISTS", "A case already exists for alert " + alertId);
        }
        var c = new InvestigationCase(alertId);
        c.setStatus(CaseStatus.OPEN.name());
        c.setAssignee(actor.username());
        c = cases.saveAndFlush(c);
        alert.setStatus(AlertStatus.IN_REVIEW.name());
        audit(actor, "CASE_OPENED", c.getId().toString(), null, snapshot(c));
        return c;
    }

    @Transactional(readOnly = true)
    public Page<InvestigationCase> search(CaseStatus status, String assignee, Pageable pageable) {
        Specification<InvestigationCase> spec = Specification.unrestricted();
        if (status != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("status"), status.name()));
        }
        if (assignee != null && !assignee.isBlank()) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("assignee"), assignee));
        }
        return cases.findAll(spec, pageable);
    }

    @Transactional(readOnly = true)
    public InvestigationCase get(Long id) {
        return find(id);
    }

    /**
     * Optimistic locking in two layers:
     * <ol>
     *   <li>The client sends the version it saw. If it differs from the stored one, the case changed
     *       after the client loaded it, so we refuse instead of silently overwriting (409).</li>
     *   <li>If two requests both pass that check at the same moment, Hibernate's
     *       {@code UPDATE ... WHERE version = ?} lets only one through; the loser gets an
     *       OptimisticLockingFailureException, which the web layer also maps to 409.</li>
     * </ol>
     */
    @Transactional
    public InvestigationCase update(Long id, UpdateCaseRequest req, Actor actor) {
        InvestigationCase c = find(id);
        if (!req.version().equals(c.getVersion())) {
            throw new ConflictException("STALE_VERSION", "Case " + id + " is at version " + c.getVersion()
                    + " but you sent " + req.version() + ". Reload it and try again.");
        }
        Map<String, Object> before = snapshot(c);

        boolean changed = applyAssignee(c, req, actor);
        changed |= applyStatus(c, req, actor);
        if (req.disposition() != null && !(req.status() == CaseStatus.CLOSED)) {
            throw new InvalidRequestException("disposition can only be set together with status CLOSED");
        }
        if (!changed) {
            return c;
        }
        c = cases.saveAndFlush(c);
        syncAlertStatus(c);
        audit(actor, "CASE_UPDATED", id.toString(), before, snapshot(c));
        return c;
    }

    @Transactional
    public CaseNote addNote(Long caseId, String body, Actor actor) {
        find(caseId);
        CaseNote note = notes.save(new CaseNote(caseId, actor.username(), body));
        audit(actor, "NOTE_ADDED", caseId.toString(), null,
                Map.of("noteId", note.getId(), "author", actor.username()));
        return note;
    }

    @Transactional(readOnly = true)
    public List<CaseNote> notes(Long caseId) {
        find(caseId);
        return notes.findByCaseIdOrderByCreatedAtAsc(caseId);
    }

    private boolean applyAssignee(InvestigationCase c, UpdateCaseRequest req, Actor actor) {
        String target = req.assignee();
        if (target == null || target.equals(c.getAssignee())) {
            return false;
        }
        // Analysts may pick up an unassigned case or keep their own; taking a case from someone
        // else, or handing one to someone else, is a supervisor decision.
        boolean selfPickup = target.equals(actor.username()) && c.getAssignee() == null;
        if (!actor.privileged() && !selfPickup) {
            throw new AccessDeniedException("Only a SUPERVISOR or ADMIN can reassign a case to or from someone else");
        }
        c.setAssignee(target);
        return true;
    }

    private boolean applyStatus(InvestigationCase c, UpdateCaseRequest req, Actor actor) {
        CaseStatus target = req.status();
        CaseStatus current = CaseStatus.valueOf(c.getStatus());
        if (target == null || target == current) {
            return false;
        }
        if (!TRANSITIONS.get(current).contains(target)) {
            throw new ConflictException("INVALID_TRANSITION", "Cannot move a case from " + current + " to " + target);
        }
        if ((target == CaseStatus.CLOSED || current == CaseStatus.CLOSED) && !actor.privileged()) {
            throw new AccessDeniedException("Only a SUPERVISOR or ADMIN can close or reopen a case");
        }
        if (target == CaseStatus.CLOSED) {
            if (req.disposition() == null) {
                throw new InvalidRequestException("disposition is required when closing a case");
            }
            c.setDisposition(req.disposition().name());
            c.setClosedAt(Instant.now());
        } else if (current == CaseStatus.CLOSED) {
            c.setDisposition(null);
            c.setClosedAt(null);
        }
        c.setStatus(target.name());
        return true;
    }

    private void syncAlertStatus(InvestigationCase c) {
        AlertStatus alertStatus = CaseStatus.valueOf(c.getStatus()) == CaseStatus.CLOSED
                ? AlertStatus.CLOSED : AlertStatus.IN_REVIEW;
        alerts.findById(c.getAlertId()).ifPresent(a -> a.setStatus(alertStatus.name()));
    }

    private InvestigationCase find(Long id) {
        return cases.findById(id).orElseThrow(() -> new NotFoundException("Case " + id + " not found"));
    }

    private Map<String, Object> snapshot(InvestigationCase c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alertId", c.getAlertId());
        m.put("status", c.getStatus());
        m.put("assignee", c.getAssignee());
        m.put("disposition", c.getDisposition());
        return m;
    }

    private void audit(Actor actor, String action, String entityId, Object before, Object after) {
        audit.save(new AuditEvent(actor.username(), action, "CASE", entityId,
                before == null ? null : mapper.writeValueAsString(before),
                after == null ? null : mapper.writeValueAsString(after)));
    }
}
