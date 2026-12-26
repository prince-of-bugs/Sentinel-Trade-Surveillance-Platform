package com.sentinel.cases.security;

import static com.sentinel.cases.security.Roles.ADMIN;
import static com.sentinel.cases.security.Roles.ANALYST;
import static com.sentinel.cases.security.Roles.SUPERVISOR;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * case-service is an OAuth2 <em>resource server</em>: it never handles passwords or logins. Keycloak
 * signs a JWT; we check the signature (via the issuer's published keys), expiry and issuer, then map
 * the token's realm roles to authorities. No session is stored, so every request stands alone and any
 * replica can serve it.
 */
@Configuration
// Turns on @PreAuthorize on controllers: a second check behind the URL rules below.
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // CSRF protects browser sessions that send cookies automatically. We use no cookies
                // and no session; the bearer token must be attached explicitly by the client.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Load balancer / ECS health checks carry no token.
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        // Spring forwards failures (a 404, an exception) to /error. If that internal hop
                        // needed a role too, a missing page would be reported as 403 instead of 404.
                        .requestMatchers("/error").permitAll()
                        // API docs describe the contract, not the data. Calls made from Swagger UI
                        // still need a token ("Authorize" button).
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html",
                                "/swagger-ui/**").permitAll()
                        // Coarse gate: any Sentinel role may reach the alert queue and cases. Which
                        // *changes* each role may make (closing, reassigning) is decided in CaseService.
                        .requestMatchers("/alerts/**", "/cases/**").hasAnyRole(ANALYST, SUPERVISOR, ADMIN)
                        // Everything else (other actuator endpoints, future admin APIs): admins only.
                        .anyRequest().hasRole(ADMIN))
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtConverter())));
        return http.build();
    }

    JwtAuthenticationConverter jwtConverter() {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new RealmRoleConverter());
        // Authentication.getName() becomes the Keycloak username (used for assignee, note author, audit).
        converter.setPrincipalClaimName("preferred_username");
        return converter;
    }
}
