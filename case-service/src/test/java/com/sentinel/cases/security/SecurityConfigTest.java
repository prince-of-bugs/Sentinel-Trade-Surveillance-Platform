package com.sentinel.cases.security;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exercises the real filter chain with fake tokens, so no Keycloak is needed. The case-service has no
 * REST controllers yet, so a throw-away controller that lives only in the test sources stands in for
 * {@code /alerts}, {@code /cases} and a non-listed path.
 */
@WebMvcTest(controllers = SecurityConfigTest.StubController.class)
@Import({SecurityConfig.class, SecurityConfigTest.StubController.class})
class SecurityConfigTest {

    @RestController
    static class StubController {
        @GetMapping("/alerts") String alerts() { return "ok"; }
        @PostMapping("/cases") String cases() { return "ok"; }
        @GetMapping("/internal/ping") String internal() { return "ok"; }
    }

    @Autowired MockMvc mvc;
    @MockitoBean JwtDecoder jwtDecoder;

    private static org.springframework.test.web.servlet.request.RequestPostProcessor role(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/alerts")).andExpect(status().isUnauthorized());
        mvc.perform(post("/cases")).andExpect(status().isUnauthorized());
    }

    @Test
    void apiDocsAndHealthNeedNoToken() throws Exception {
        // Not served in this slice (404), but crucially not 401: the security chain let them through.
        mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/health")).andExpect(status().isNotFound());
    }

    @Test
    void invalidTokenIs401() throws Exception {
        when(jwtDecoder.decode("forged")).thenThrow(new BadJwtException("bad signature"));
        mvc.perform(get("/alerts").header("Authorization", "Bearer forged")).andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithoutSentinelRoleIs403() throws Exception {
        mvc.perform(get("/alerts").with(jwt())).andExpect(status().isForbidden());
        mvc.perform(get("/alerts").with(role("SOMETHING_ELSE"))).andExpect(status().isForbidden());
    }

    @Test
    void allThreeRolesMayReachAlertsAndCases() throws Exception {
        for (String role : List.of(Roles.ANALYST, Roles.SUPERVISOR, Roles.ADMIN)) {
            mvc.perform(get("/alerts").with(role(role))).andExpect(status().isOk());
            mvc.perform(post("/cases").with(role(role))).andExpect(status().isOk());
        }
    }

    @Test
    void otherPathsAreAdminOnly() throws Exception {
        mvc.perform(get("/internal/ping").with(role(Roles.ANALYST))).andExpect(status().isForbidden());
        mvc.perform(get("/internal/ping").with(role(Roles.SUPERVISOR))).andExpect(status().isForbidden());
        mvc.perform(get("/internal/ping").with(role(Roles.ADMIN))).andExpect(status().isOk());
    }

    @Test
    void authorizedCallerGets404NotMisleading403ForUnknownAlertsPath() throws Exception {
        mvc.perform(get("/alerts/does-not-exist").with(role(Roles.ANALYST))).andExpect(status().isNotFound());
    }

    /** Full path: Bearer header -> decoder -> RealmRoleConverter -> authorization rule. */
    @Test
    void keycloakRealmRolesInTheTokenGrantAccess() throws Exception {
        when(jwtDecoder.decode("analyst-token")).thenReturn(tokenWithRoles(List.of("ANALYST", "offline_access")));
        mvc.perform(get("/alerts").header("Authorization", "Bearer analyst-token")).andExpect(status().isOk());
        mvc.perform(get("/internal/ping").header("Authorization", "Bearer analyst-token"))
                .andExpect(status().isForbidden());

        when(jwtDecoder.decode("admin-token")).thenReturn(tokenWithRoles(List.of("ADMIN")));
        mvc.perform(get("/internal/ping").header("Authorization", "Bearer admin-token")).andExpect(status().isOk());
    }

    static Jwt tokenWithRoles(List<String> roles) {
        return Jwt.withTokenValue("t").header("alg", "none").subject("user-1")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
                .claim("realm_access", Map.of("roles", roles)).build();
    }
}
