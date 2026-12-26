package com.sentinel.cases.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class RealmRoleConverterTest {

    private final RealmRoleConverter converter = new RealmRoleConverter();

    private static Jwt jwt(Map<String, Object> claims) {
        return Jwt.withTokenValue("t").header("alg", "none").claims(c -> c.putAll(claims))
                .claim("sub", "u").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }

    @Test
    void mapsSentinelRolesWithRolePrefixAndIgnoresKeycloakInternals() {
        var authorities = converter.convert(jwt(Map.of("realm_access",
                Map.of("roles", List.of("SUPERVISOR", "offline_access", "default-roles-sentinel")))));
        assertThat(authorities).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_SUPERVISOR");
    }

    @Test
    void missingOrMalformedClaimMeansNoAuthorities() {
        assertThat(converter.convert(jwt(Map.of()))).isEmpty();
        assertThat(converter.convert(jwt(Map.of("realm_access", "nope")))).isEmpty();
        assertThat(converter.convert(jwt(Map.of("realm_access", Map.of("roles", "ADMIN"))))).isEmpty();
    }
}
