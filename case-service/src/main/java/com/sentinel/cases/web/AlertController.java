package com.sentinel.cases.web;

import com.sentinel.cases.domain.AlertStatus;
import com.sentinel.cases.security.Roles;
import com.sentinel.cases.service.AlertQueryService;
import com.sentinel.cases.service.ApiExceptions.InvalidRequestException;
import com.sentinel.cases.web.AlertDtos.AlertDetail;
import com.sentinel.cases.web.AlertDtos.AlertSummary;
import com.sentinel.common.events.Severity;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/alerts")
@Tag(name = "Alerts", description = "The analyst queue. Read-only: alerts are created by the surveillance pipeline.")
@PreAuthorize("hasAnyRole('" + Roles.ANALYST + "','" + Roles.SUPERVISOR + "','" + Roles.ADMIN + "')")
public class AlertController {

    static final int MAX_PAGE_SIZE = 100;

    private final AlertQueryService service;
    private final JsonMapper mapper;

    public AlertController(AlertQueryService service, JsonMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping
    @Operation(summary = "List alerts, newest first",
            description = "Paged. Filter by status and/or severity. Page size is capped at " + MAX_PAGE_SIZE + ".")
    @ApiResponse(responseCode = "200", description = "A page of alerts")
    @ApiResponse(responseCode = "400", description = "Unknown status/severity or bad paging parameter",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content)
    @ApiResponse(responseCode = "403", description = "Token lacks ANALYST, SUPERVISOR or ADMIN", content = @Content)
    public PageResponse<AlertSummary> list(
            @Parameter(description = "OPEN, IN_REVIEW or CLOSED") @RequestParam(required = false) AlertStatus status,
            @Parameter(description = "LOW, MEDIUM, HIGH or CRITICAL") @RequestParam(required = false) Severity severity,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1) {
            throw new InvalidRequestException(
                    "page must be >= 0 and size must be >= 1");
        }
        var pageable = PageRequest.of(page, Math.min(size, MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "raisedAt").and(Sort.by("id")));
        return PageResponse.of(service.search(status, severity, pageable), AlertSummary::from);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get one alert with its evidence")
    @ApiResponse(responseCode = "200", description = "The alert")
    @ApiResponse(responseCode = "401", description = "Missing or invalid token", content = @Content)
    @ApiResponse(responseCode = "403", description = "Token lacks ANALYST, SUPERVISOR or ADMIN", content = @Content)
    @ApiResponse(responseCode = "404", description = "No such alert",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public AlertDetail get(@PathVariable String id) {
        var alert = service.get(id);
        return AlertDetail.from(alert, parseEvidence(alert.getEvidence()));
    }

    private JsonNode parseEvidence(String json) {
        try {
            return mapper.readTree(json);
        } catch (JacksonException e) {
            throw new IllegalStateException("Stored evidence is not valid JSON", e);
        }
    }
}
