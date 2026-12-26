package com.sentinel.cases.security;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Turns Keycloak's {@code realm_access.roles} claim into Spring authorities ({@code ROLE_ANALYST}...).
 * <p>
 * Keycloak puts realm roles in a nested claim, which Spring does not look at by default (it reads
 * {@code scope}). Only the three Sentinel roles are mapped, so Keycloak's own roles
 * ({@code offline_access}, {@code default-roles-sentinel}) never become authorities.
 */
public class RealmRoleConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    private static final Set<String> SENTINEL_ROLES = Set.of(Roles.ANALYST, Roles.SUPERVISOR, Roles.ADMIN);

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        if (!(jwt.getClaim("realm_access") instanceof Map<?, ?> realmAccess)
                || !(realmAccess.get("roles") instanceof Collection<?> roles)) {
            return List.of();
        }
        return roles.stream()
                .map(String::valueOf)
                .filter(SENTINEL_ROLES::contains)
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .toList();
    }
}
