package com.sentinel.cases.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Metadata for the generated OpenAPI document. Endpoints themselves are discovered from the Spring MVC
 * controllers, so new REST endpoints appear in the docs without touching this class. Every operation
 * is marked as needing the bearer token, which makes Swagger UI show the "Authorize" button.
 */
@Configuration
public class OpenApiConfig {

    static final String BEARER = "bearer-jwt";

    @Bean
    OpenAPI sentinelOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Sentinel case-service API")
                        .version("v1")
                        .description("Alerts, investigation cases and notes. Authenticate with a Keycloak JWT "
                                + "carrying the role ANALYST, SUPERVISOR or ADMIN."))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
