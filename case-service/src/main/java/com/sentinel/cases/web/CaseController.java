package com.sentinel.cases.web;

import com.sentinel.cases.domain.CaseStatus;
import com.sentinel.cases.security.Roles;
import com.sentinel.cases.service.Actor;
import com.sentinel.cases.service.ApiExceptions.InvalidRequestException;
import com.sentinel.cases.service.CaseService;
import com.sentinel.cases.web.CaseDtos.CaseResponse;
import com.sentinel.cases.web.CaseDtos.CreateCaseRequest;
import com.sentinel.cases.web.CaseDtos.CreateNoteRequest;
import com.sentinel.cases.web.CaseDtos.NoteResponse;
import com.sentinel.cases.web.CaseDtos.UpdateCaseRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/cases")
@Tag(name = "Cases", description = "Investigation cases, one per alert, with notes and an audit trail")
@PreAuthorize("hasAnyRole('" + Roles.ANALYST + "','" + Roles.SUPERVISOR + "','" + Roles.ADMIN + "')")
public class CaseController {

    private final CaseService service;

    public CaseController(CaseService service) {
        this.service = service;
    }

    @PostMapping
    @Operation(summary = "Open a case from an alert",
            description = "The caller becomes the assignee; the alert moves to IN_REVIEW. One case per alert.")
    @ApiResponse(responseCode = "201", description = "Case opened")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content)
    @ApiResponse(responseCode = "403", description = "Token lacks ANALYST, SUPERVISOR or ADMIN", content = @Content)
    @ApiResponse(responseCode = "404", description = "No such alert", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "A case already exists for this alert", content = @Content(schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<CaseResponse> open(@Valid @RequestBody CreateCaseRequest req, Authentication auth) {
        var created = CaseResponse.from(service.open(req.alertId(), actor(auth)));
        return ResponseEntity.created(URI.create("/cases/" + created.id())).body(created);
    }

    @GetMapping
    @Operation(summary = "List cases, newest first", description = "Paged, optionally filtered by status and assignee.")
    @ApiResponse(responseCode = "200", description = "A page of cases")
    @ApiResponse(responseCode = "400", description = "Bad filter or paging parameter", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content)
    @ApiResponse(responseCode = "403", description = "Token lacks ANALYST, SUPERVISOR or ADMIN", content = @Content)
    public PageResponse<CaseResponse> list(@RequestParam(required = false) CaseStatus status,
                                           @RequestParam(required = false) String assignee,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1) {
            throw new InvalidRequestException("page must be >= 0 and size must be >= 1");
        }
        var pageable = PageRequest.of(page, Math.min(size, AlertController.MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "openedAt").and(Sort.by("id")));
        return PageResponse.of(service.search(status, assignee, pageable), CaseResponse::from);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get one case")
    @ApiResponse(responseCode = "200", description = "The case, including its current version")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content)
    @ApiResponse(responseCode = "403", description = "Token lacks ANALYST, SUPERVISOR or ADMIN", content = @Content)
    @ApiResponse(responseCode = "404", description = "No such case", content = @Content(schema = @Schema(implementation = ApiError.class)))
    public CaseResponse get(@PathVariable Long id) {
        return CaseResponse.from(service.get(id));
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Change a case's status or assignee",
            description = """
                    Send the `version` you last read. Workflow: OPEN -> IN_PROGRESS -> CLOSED (CLOSED needs a \
                    disposition). ANALYST may start work and assign themselves; closing, reopening and assigning \
                    to/from other people need SUPERVISOR or ADMIN.""")
    @ApiResponse(responseCode = "200", description = "Updated case with its new version")
    @ApiResponse(responseCode = "400", description = "Validation failed or disposition missing", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content)
    @ApiResponse(responseCode = "403", description = "This change needs SUPERVISOR or ADMIN", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "404", description = "No such case", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "409", description = "Stale version (STALE_VERSION) or illegal status move (INVALID_TRANSITION)", content = @Content(schema = @Schema(implementation = ApiError.class)))
    public CaseResponse update(@PathVariable Long id, @Valid @RequestBody UpdateCaseRequest req, Authentication auth) {
        return CaseResponse.from(service.update(id, req, actor(auth)));
    }

    @PostMapping("/{id}/notes")
    @Operation(summary = "Add a note to a case")
    @ApiResponse(responseCode = "201", description = "Note added")
    @ApiResponse(responseCode = "400", description = "Blank or too long", content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content)
    @ApiResponse(responseCode = "403", description = "Token lacks ANALYST, SUPERVISOR or ADMIN", content = @Content)
    @ApiResponse(responseCode = "404", description = "No such case", content = @Content(schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<NoteResponse> addNote(@PathVariable Long id, @Valid @RequestBody CreateNoteRequest req,
                                                Authentication auth) {
        var note = NoteResponse.from(service.addNote(id, req.body(), actor(auth)));
        return ResponseEntity.created(URI.create("/cases/" + id + "/notes/" + note.id())).body(note);
    }

    @GetMapping("/{id}/notes")
    @Operation(summary = "List a case's notes, oldest first")
    @ApiResponse(responseCode = "200", description = "The notes")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content)
    @ApiResponse(responseCode = "403", description = "Token lacks ANALYST, SUPERVISOR or ADMIN", content = @Content)
    @ApiResponse(responseCode = "404", description = "No such case", content = @Content(schema = @Schema(implementation = ApiError.class)))
    public List<NoteResponse> notes(@PathVariable Long id) {
        return service.notes(id).stream().map(NoteResponse::from).toList();
    }

    /** Username comes from the token (preferred_username); "privileged" means SUPERVISOR or ADMIN. */
    static Actor actor(Authentication auth) {
        boolean privileged = auth.getAuthorities().stream().anyMatch(a ->
                a.getAuthority().equals("ROLE_" + Roles.SUPERVISOR) || a.getAuthority().equals("ROLE_" + Roles.ADMIN));
        return new Actor(auth.getName(), privileged);
    }
}
