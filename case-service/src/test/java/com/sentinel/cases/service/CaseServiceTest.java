package com.sentinel.cases.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sentinel.cases.domain.Alert;
import com.sentinel.cases.domain.AuditEvent;
import com.sentinel.cases.domain.CaseStatus;
import com.sentinel.cases.domain.Disposition;
import com.sentinel.cases.domain.InvestigationCase;
import com.sentinel.cases.repository.AlertRepository;
import com.sentinel.cases.repository.AuditEventRepository;
import com.sentinel.cases.repository.CaseNoteRepository;
import com.sentinel.cases.repository.InvestigationCaseRepository;
import com.sentinel.cases.service.ApiExceptions.ConflictException;
import com.sentinel.cases.service.ApiExceptions.InvalidRequestException;
import com.sentinel.cases.service.ApiExceptions.NotFoundException;
import com.sentinel.cases.web.CaseDtos.UpdateCaseRequest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CaseServiceTest {

    @Mock InvestigationCaseRepository cases;
    @Mock AlertRepository alerts;
    @Mock CaseNoteRepository notes;
    @Mock AuditEventRepository audit;

    CaseService service;
    final Actor analyst = new Actor("analyst", false);
    final Actor otherAnalyst = new Actor("analyst2", false);
    final Actor supervisor = new Actor("supervisor", true);

    @BeforeEach
    void setUp() {
        service = new CaseService(cases, alerts, notes, audit, JsonMapper.builder().build());
        when(cases.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private InvestigationCase existing(CaseStatus status, String assignee, long version) {
        var c = new InvestigationCase("alert-1");
        ReflectionTestUtils.setField(c, "id", 7L);
        ReflectionTestUtils.setField(c, "version", version);
        c.setStatus(status.name());
        c.setAssignee(assignee);
        when(cases.findById(7L)).thenReturn(Optional.of(c));
        when(alerts.findById("alert-1")).thenReturn(Optional.of(org.mockito.Mockito.mock(Alert.class)));
        return c;
    }

    private static UpdateCaseRequest req(long version, CaseStatus status, String assignee, Disposition d) {
        return new UpdateCaseRequest(version, status, assignee, d);
    }

    // ---- open ----

    @Test
    void openCreatesCaseAssignedToCallerMarksAlertInReviewAndAudits() {
        var alert = org.mockito.Mockito.mock(Alert.class);
        when(alerts.findById("alert-1")).thenReturn(Optional.of(alert));
        when(cases.existsByAlertId("alert-1")).thenReturn(false);
        when(cases.saveAndFlush(any())).thenAnswer(inv -> {
            InvestigationCase c = inv.getArgument(0);
            ReflectionTestUtils.setField(c, "id", 7L);
            return c;
        });

        var c = service.open("alert-1", analyst);

        assertThat(c.getAssignee()).isEqualTo("analyst");
        assertThat(c.getStatus()).isEqualTo("OPEN");
        verify(alert).setStatus("IN_REVIEW");
        var captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).save(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo("CASE_OPENED");
        assertThat(captor.getValue().getActor()).isEqualTo("analyst");
        assertThat(captor.getValue().getAfterState()).contains("\"status\":\"OPEN\"");
    }

    @Test
    void openUnknownAlertIs404() {
        when(alerts.findById("nope")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.open("nope", analyst)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void openSecondCaseForSameAlertIsConflict() {
        when(alerts.findById("alert-1")).thenReturn(Optional.of(org.mockito.Mockito.mock(Alert.class)));
        when(cases.existsByAlertId("alert-1")).thenReturn(true);
        assertThatThrownBy(() -> service.open("alert-1", analyst))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("CASE_EXISTS"));
        verify(cases, never()).saveAndFlush(any());
    }

    // ---- optimistic locking ----

    @Test
    void staleVersionIsRejectedBeforeAnyChange() {
        existing(CaseStatus.OPEN, "analyst", 3);
        assertThatThrownBy(() -> service.update(7L, req(2, CaseStatus.IN_PROGRESS, null, null), analyst))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("STALE_VERSION"));
        verify(cases, never()).saveAndFlush(any());
        verify(audit, never()).save(any());
    }

    // ---- workflow and roles ----

    @Test
    void analystCanStartWorkAndItIsAudited() {
        var c = existing(CaseStatus.OPEN, "analyst", 0);
        var result = service.update(7L, req(0, CaseStatus.IN_PROGRESS, null, null), analyst);

        assertThat(result.getStatus()).isEqualTo("IN_PROGRESS");
        var captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).save(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo("CASE_UPDATED");
        assertThat(captor.getValue().getBeforeState()).contains("\"status\":\"OPEN\"");
        assertThat(captor.getValue().getAfterState()).contains("\"status\":\"IN_PROGRESS\"");
    }

    @Test
    void analystCannotCloseButSupervisorCan() {
        existing(CaseStatus.IN_PROGRESS, "analyst", 1);
        assertThatThrownBy(() -> service.update(7L, req(1, CaseStatus.CLOSED, null, Disposition.SUSPICIOUS), analyst))
                .isInstanceOf(AccessDeniedException.class);

        var closed = service.update(7L, req(1, CaseStatus.CLOSED, null, Disposition.SUSPICIOUS), supervisor);
        assertThat(closed.getStatus()).isEqualTo("CLOSED");
        assertThat(closed.getDisposition()).isEqualTo("SUSPICIOUS");
        assertThat(closed.getClosedAt()).isNotNull();
    }

    @Test
    void closingWithoutDispositionIs400() {
        existing(CaseStatus.IN_PROGRESS, "analyst", 1);
        assertThatThrownBy(() -> service.update(7L, req(1, CaseStatus.CLOSED, null, null), supervisor))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void dispositionWithoutClosingIs400() {
        existing(CaseStatus.OPEN, "analyst", 0);
        assertThatThrownBy(() -> service.update(7L, req(0, CaseStatus.IN_PROGRESS, null, Disposition.SUSPICIOUS), supervisor))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void illegalTransitionIsConflict() {
        existing(CaseStatus.IN_PROGRESS, "analyst", 1);
        assertThatThrownBy(() -> service.update(7L, req(1, CaseStatus.OPEN, null, null), supervisor))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.code()).isEqualTo("INVALID_TRANSITION"));
    }

    @Test
    void reopeningNeedsSupervisorAndClearsDisposition() {
        var c = existing(CaseStatus.CLOSED, "analyst", 4);
        c.setDisposition("FALSE_POSITIVE");
        assertThatThrownBy(() -> service.update(7L, req(4, CaseStatus.IN_PROGRESS, null, null), analyst))
                .isInstanceOf(AccessDeniedException.class);

        var reopened = service.update(7L, req(4, CaseStatus.IN_PROGRESS, null, null), supervisor);
        assertThat(reopened.getDisposition()).isNull();
        assertThat(reopened.getClosedAt()).isNull();
    }

    @Test
    void analystMayPickUpUnassignedCaseForThemselvesOnly() {
        existing(CaseStatus.OPEN, null, 0);
        assertThat(service.update(7L, req(0, null, "analyst", null), analyst).getAssignee()).isEqualTo("analyst");
    }

    @Test
    void analystCannotAssignToSomeoneElseOrTakeOverAnotherAnalystsCase() {
        existing(CaseStatus.OPEN, null, 0);
        assertThatThrownBy(() -> service.update(7L, req(0, null, "analyst2", null), analyst))
                .isInstanceOf(AccessDeniedException.class);

        existing(CaseStatus.OPEN, "analyst2", 0);
        assertThatThrownBy(() -> service.update(7L, req(0, null, "analyst", null), analyst))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void supervisorCanReassign() {
        existing(CaseStatus.OPEN, "analyst", 0);
        assertThat(service.update(7L, req(0, null, "analyst2", null), supervisor).getAssignee()).isEqualTo("analyst2");
    }

    @Test
    void noOpUpdateWritesNothing() {
        existing(CaseStatus.OPEN, "analyst", 0);
        service.update(7L, req(0, CaseStatus.OPEN, "analyst", null), analyst);
        verify(cases, never()).saveAndFlush(any());
        verify(audit, never()).save(any());
    }

    // ---- notes ----

    @Test
    void noteIsStoredWithCallerAsAuthorAndAudited() {
        existing(CaseStatus.OPEN, "analyst", 0);
        when(notes.save(any())).thenAnswer(inv -> {
            var n = (com.sentinel.cases.domain.CaseNote) inv.getArgument(0);
            ReflectionTestUtils.setField(n, "id", 11L);
            return n;
        });

        var note = service.addNote(7L, "checked the order book", otherAnalyst);

        assertThat(note.getAuthor()).isEqualTo("analyst2");
        var captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).save(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo("NOTE_ADDED");
        assertThat(captor.getValue().getEntityId()).isEqualTo("7");
    }

    @Test
    void noteOnUnknownCaseIs404() {
        when(cases.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.addNote(99L, "x", analyst)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.notes(99L)).isInstanceOf(NotFoundException.class);
    }
}
