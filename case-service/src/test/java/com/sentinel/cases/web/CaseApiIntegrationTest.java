package com.sentinel.cases.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The REST API end to end: real security filter chain (with Keycloak-shaped tokens), real controllers,
 * services, Hibernate and PostgreSQL with the Flyway schema. Kafka's listener is switched off because
 * nothing here needs it. Skipped without Docker; CI has it.
 */
@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class CaseApiIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean JwtDecoder jwtDecoder;

    // ---------- helpers ----------

    /** Registers a fake Keycloak access token for {@code user} with {@code roles} and returns the header value. */
    private String token(String user, String... roles) {
        String value = "tok-" + UUID.randomUUID();
        when(jwtDecoder.decode(value)).thenReturn(Jwt.withTokenValue(value).header("alg", "none")
                .subject("sub-" + user).claim("preferred_username", user)
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build());
        return "Bearer " + value;
    }

    private String analyst() { return token("alice", "ANALYST"); }
    private String supervisor() { return token("sam", "SUPERVISOR"); }

    private String seedAlert(String severity, String status) {
        String id = "alert-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO alert (id, rule_type, severity, account_id, symbol, summary, risk_score, status, evidence, raised_at)
                VALUES (?, 'EXCESSIVE_CANCELS', ?, 'ACC-1', 'AAPL', '12 cancels per fill', 70, ?,
                        CAST('{"evidenceEventIds":["e1","e2"]}' AS jsonb), now())
                """, id, severity, status);
        return id;
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req,
                               String auth, String json) throws Exception {
        if (auth != null) {
            req.header("Authorization", auth);
        }
        if (json != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mvc.perform(req);
    }

    private long openCase(String alertId, String auth) throws Exception {
        String body = send(post("/cases"), auth, "{\"alertId\":\"" + alertId + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) com.jayway.jsonpath.JsonPath.read(body, "$.id")).longValue();
    }

    private int auditCount(String action, long caseId) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_event WHERE action = ? AND entity_id = ?",
                Integer.class, action, String.valueOf(caseId));
    }

    // ---------- authentication / roles per endpoint ----------

    @Test
    void everyEndpointRejectsMissingTokenWith401() throws Exception {
        send(get("/alerts"), null, null).andExpect(status().isUnauthorized());
        send(get("/alerts/x"), null, null).andExpect(status().isUnauthorized());
        send(get("/cases"), null, null).andExpect(status().isUnauthorized());
        send(post("/cases"), null, "{}").andExpect(status().isUnauthorized());
        send(patch("/cases/1"), null, "{}").andExpect(status().isUnauthorized());
        send(post("/cases/1/notes"), null, "{}").andExpect(status().isUnauthorized());
        send(get("/cases/1/notes"), null, null).andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithoutSentinelRoleIs403() throws Exception {
        String nobody = token("mallory", "offline_access");
        send(get("/alerts"), nobody, null).andExpect(status().isForbidden());
        send(get("/cases"), nobody, null).andExpect(status().isForbidden());
        send(post("/cases"), nobody, "{\"alertId\":\"a\"}").andExpect(status().isForbidden());
    }

    @Test
    void allThreeRolesCanReadAlertsAndCases() throws Exception {
        for (String role : List.of("ANALYST", "SUPERVISOR", "ADMIN")) {
            String auth = token("u-" + role, role);
            send(get("/alerts"), auth, null).andExpect(status().isOk());
            send(get("/cases"), auth, null).andExpect(status().isOk());
        }
    }

    @Test
    void openApiDocumentListsEveryEndpointWithBearerAuth() throws Exception {
        send(get("/v3/api-docs"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/alerts'].get.summary").isNotEmpty())
                .andExpect(jsonPath("$.paths['/alerts/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/cases'].get").exists())
                .andExpect(jsonPath("$.paths['/cases'].post.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/cases/{id}'].get").exists())
                .andExpect(jsonPath("$.paths['/cases/{id}'].patch.responses['409']").exists())
                .andExpect(jsonPath("$.paths['/cases/{id}/notes'].get").exists())
                .andExpect(jsonPath("$.paths['/cases/{id}/notes'].post").exists())
                .andExpect(jsonPath("$.components.securitySchemes['bearer-jwt'].scheme").value("bearer"));
    }

    // ---------- alerts ----------

    @Test
    void alertsAreFilteredAndPaged() throws Exception {
        String high = seedAlert("CRITICAL", "OPEN");
        seedAlert("LOW", "OPEN");
        String closed = seedAlert("CRITICAL", "CLOSED");

        send(get("/alerts?severity=CRITICAL&status=OPEN&size=100"), analyst(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id=='" + high + "')]").exists())
                .andExpect(jsonPath("$.content[?(@.id=='" + closed + "')]").doesNotExist())
                .andExpect(jsonPath("$.content[?(@.severity!='CRITICAL')]").doesNotExist());

        send(get("/alerts?size=1&page=0"), analyst(), null)
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalElements").isNumber());
    }

    @Test
    void alertDetailIncludesEvidenceAsJsonObject() throws Exception {
        String id = seedAlert("HIGH", "OPEN");
        send(get("/alerts/" + id), analyst(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.evidence.evidenceEventIds[0]").value("e1"))
                .andExpect(jsonPath("$.riskScore").value(70));
    }

    @Test
    void alertErrorsUseTheCommonErrorShape() throws Exception {
        send(get("/alerts/does-not-exist"), analyst(), null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        send(get("/alerts?severity=BANANA"), analyst(), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        send(get("/alerts?size=0"), analyst(), null).andExpect(status().isBadRequest());
    }

    // ---------- cases ----------

    @Test
    void openCaseAssignsCallerMovesAlertToInReviewAndWritesAudit() throws Exception {
        String alertId = seedAlert("HIGH", "OPEN");
        String body = send(post("/cases"), analyst(), "{\"alertId\":\"" + alertId + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assignee").value("alice"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.version").value(0))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) com.jayway.jsonpath.JsonPath.read(body, "$.id")).longValue();

        assertThat(jdbc.queryForObject("SELECT status FROM alert WHERE id = ?", String.class, alertId))
                .isEqualTo("IN_REVIEW");
        assertThat(auditCount("CASE_OPENED", id)).isEqualTo(1);
        // The audit JSON must be a real JSON object, not a JSON-encoded string.
        assertThat(jdbc.queryForObject("SELECT after_state->>'status' FROM audit_event WHERE action='CASE_OPENED' AND entity_id=?",
                String.class, String.valueOf(id))).isEqualTo("OPEN");
        send(get("/cases/" + id), analyst(), null).andExpect(status().isOk()).andExpect(jsonPath("$.alertId").value(alertId));
    }

    @Test
    void openCaseErrors() throws Exception {
        String alertId = seedAlert("HIGH", "OPEN");
        openCase(alertId, analyst());
        send(post("/cases"), analyst(), "{\"alertId\":\"" + alertId + "\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CASE_EXISTS"));
        send(post("/cases"), analyst(), "{\"alertId\":\"ghost\"}").andExpect(status().isNotFound());
        send(post("/cases"), analyst(), "{\"alertId\":\"\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        send(post("/cases"), analyst(), "{not json").andExpect(status().isBadRequest());
    }

    @Test
    void workflowRolesAnalystWorksSupervisorCloses() throws Exception {
        long id = openCase(seedAlert("HIGH", "OPEN"), analyst());

        send(patch("/cases/" + id), analyst(), "{\"version\":0,\"status\":\"IN_PROGRESS\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.version").value(1));

        // analyst may not close
        send(patch("/cases/" + id), analyst(), "{\"version\":1,\"status\":\"CLOSED\",\"disposition\":\"SUSPICIOUS\"}")
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        // supervisor must give a disposition
        send(patch("/cases/" + id), supervisor(), "{\"version\":1,\"status\":\"CLOSED\"}")
                .andExpect(status().isBadRequest());
        send(patch("/cases/" + id), supervisor(), "{\"version\":1,\"status\":\"CLOSED\",\"disposition\":\"SUSPICIOUS\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.disposition").value("SUSPICIOUS"))
                .andExpect(jsonPath("$.closedAt").isNotEmpty());

        assertThat(jdbc.queryForObject("SELECT a.status FROM alert a JOIN investigation_case c ON c.alert_id = a.id WHERE c.id = ?",
                String.class, id)).isEqualTo("CLOSED");
        assertThat(auditCount("CASE_UPDATED", id)).isEqualTo(2);
        // failed attempts left no trace and changed nothing
        assertThat(jdbc.queryForObject("SELECT version FROM investigation_case WHERE id = ?", Long.class, id)).isEqualTo(2L);
    }

    @Test
    void analystCannotReassignToSomeoneElse() throws Exception {
        long id = openCase(seedAlert("HIGH", "OPEN"), analyst());
        send(patch("/cases/" + id), analyst(), "{\"version\":0,\"assignee\":\"bob\"}").andExpect(status().isForbidden());
        send(patch("/cases/" + id), supervisor(), "{\"version\":0,\"assignee\":\"bob\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.assignee").value("bob"));
    }

    @Test
    void staleVersionIs409AndInvalidInputIs400() throws Exception {
        long id = openCase(seedAlert("HIGH", "OPEN"), analyst());
        send(patch("/cases/" + id), analyst(), "{\"version\":0,\"status\":\"IN_PROGRESS\"}").andExpect(status().isOk());

        // someone still holding version 0 tries to write
        send(patch("/cases/" + id), analyst(), "{\"version\":0,\"status\":\"IN_PROGRESS\",\"assignee\":\"alice\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_VERSION"));
        send(patch("/cases/" + id), analyst(), "{\"status\":\"IN_PROGRESS\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        send(patch("/cases/" + id), analyst(), "{\"version\":1,\"status\":\"NONSENSE\"}").andExpect(status().isBadRequest());
        send(patch("/cases/" + id), supervisor(), "{\"version\":1,\"status\":\"OPEN\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
        send(patch("/cases/999999"), analyst(), "{\"version\":0}").andExpect(status().isNotFound());
    }

    @Test
    void twoSimultaneousUpdatesWithTheSameVersionOnlyOneWins() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 10; round++) {
                long id = openCase(seedAlert("HIGH", "OPEN"), analyst());
                String a = analyst();
                String b = token("bob", "ANALYST");
                var start = new CountDownLatch(1);
                List<Future<Integer>> results = new ArrayList<>();
                for (String auth : List.of(a, b)) {
                    results.add(pool.submit(() -> {
                        start.await();
                        // both think they are updating version 0 of the case
                        return send(patch("/cases/" + id), auth, "{\"version\":0,\"status\":\"IN_PROGRESS\"}")
                                .andReturn().getResponse().getStatus();
                    }));
                }
                start.countDown();
                List<Integer> codes = List.of(results.get(0).get(), results.get(1).get());

                assertThat(codes).as("round %d: exactly one winner, one 409", round).containsExactlyInAnyOrder(200, 409);
                assertThat(jdbc.queryForObject("SELECT version FROM investigation_case WHERE id = ?", Long.class, id))
                        .as("the loser must not have bumped the version").isEqualTo(1L);
                assertThat(auditCount("CASE_UPDATED", id)).as("only the winner is audited").isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------- notes ----------

    @Test
    void notesAreAddedListedInOrderAndAudited() throws Exception {
        long id = openCase(seedAlert("HIGH", "OPEN"), analyst());
        send(post("/cases/" + id + "/notes"), analyst(), "{\"body\":\"first look\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.author").value("alice"));
        send(post("/cases/" + id + "/notes"), supervisor(), "{\"body\":\"agree, escalate\"}").andExpect(status().isCreated());

        send(get("/cases/" + id + "/notes"), analyst(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].body").value("first look"))
                .andExpect(jsonPath("$[1].author").value("sam"));
        assertThat(auditCount("NOTE_ADDED", id)).isEqualTo(2);

        send(post("/cases/" + id + "/notes"), analyst(), "{\"body\":\"  \"}").andExpect(status().isBadRequest());
        send(post("/cases/424242/notes"), analyst(), "{\"body\":\"x\"}").andExpect(status().isNotFound());
        send(get("/cases/424242/notes"), analyst(), null).andExpect(status().isNotFound());
    }

    @Test
    void caseListCanBeFilteredByStatusAndAssignee() throws Exception {
        long id = openCase(seedAlert("HIGH", "OPEN"), token("zed", "ANALYST"));
        send(get("/cases?assignee=zed&status=OPEN"), analyst(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id==" + id + ")]").exists());
        send(get("/cases?assignee=zed&status=CLOSED"), analyst(), null)
                .andExpect(jsonPath("$.content.length()").value(0));
    }
}
