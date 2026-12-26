package com.sentinel.cases.web;

import com.sentinel.cases.domain.CaseNote;
import com.sentinel.cases.domain.CaseStatus;
import com.sentinel.cases.domain.Disposition;
import com.sentinel.cases.domain.InvestigationCase;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public final class CaseDtos {

    private CaseDtos() {
    }

    public record CreateCaseRequest(@NotBlank @Size(max = 64) @Schema(example = "alert-123") String alertId) {
    }

    /**
     * Partial update: a null field means "leave unchanged". {@code version} is mandatory: it is the
     * version the client last saw, and the update is rejected with 409 if the case has moved on since.
     */
    public record UpdateCaseRequest(
            @NotNull @Schema(description = "The version you last read; 409 if the case changed since") Long version,
            @Schema(description = "OPEN, IN_PROGRESS or CLOSED. CLOSED needs SUPERVISOR/ADMIN and a disposition")
            CaseStatus status,
            @Size(max = 64) @Schema(description = "Username to assign. Analysts may only assign themselves")
            String assignee,
            @Schema(description = "Required when closing") Disposition disposition) {
    }

    public record CaseResponse(Long id, String alertId, String assignee, String status, String disposition,
                               String aiSummary, Instant openedAt, Instant closedAt, Long version) {
        public static CaseResponse from(InvestigationCase c) {
            return new CaseResponse(c.getId(), c.getAlertId(), c.getAssignee(), c.getStatus(), c.getDisposition(),
                    c.getAiSummary(), c.getOpenedAt(), c.getClosedAt(), c.getVersion());
        }
    }

    public record CreateNoteRequest(@NotBlank @Size(max = 4000) String body) {
    }

    public record NoteResponse(Long id, Long caseId, String author, String body, Instant createdAt) {
        public static NoteResponse from(CaseNote n) {
            return new NoteResponse(n.getId(), n.getCaseId(), n.getAuthor(), n.getBody(), n.getCreatedAt());
        }
    }
}
