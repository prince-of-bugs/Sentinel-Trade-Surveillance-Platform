package com.sentinel.cases.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.security.SecurityScheme;
import org.junit.jupiter.api.Test;

class OpenApiConfigTest {

    @Test
    void declaresBearerJwtSchemeAndRequiresItGlobally() {
        var api = new OpenApiConfig().sentinelOpenApi();

        SecurityScheme scheme = api.getComponents().getSecuritySchemes().get(OpenApiConfig.BEARER);
        assertThat(scheme.getType()).isEqualTo(SecurityScheme.Type.HTTP);
        assertThat(scheme.getScheme()).isEqualTo("bearer");
        assertThat(scheme.getBearerFormat()).isEqualTo("JWT");
        assertThat(api.getSecurity()).anySatisfy(req -> assertThat(req).containsKey(OpenApiConfig.BEARER));
        assertThat(api.getInfo().getTitle()).contains("case-service");
    }
}
