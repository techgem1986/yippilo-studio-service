package com.yippilo.studio.api.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Springdoc metadata for the versioned {@code /api/v1} contract. */
@Configuration
public class OpenApiConfiguration {

  public static final String SESSION_COOKIE_SCHEME = "sessionCookie";

  @Bean
  public OpenAPI yippiloStudioOpenApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("Yippilo Studio API")
                .version("v1")
                .description(
                    "Local-first AI video production and social publishing API. "
                        + "The generated document is supplemented by the reviewed contract in "
                        + "yippilo-studio-api/src/main/resources/openapi/yippilo-studio-api.yaml.")
                .contact(new Contact().name("Yippilo Studio"))
                .license(new License().name("Proprietary / local install")))
        .components(
            new Components()
                .addSecuritySchemes(
                    SESSION_COOKIE_SCHEME,
                    new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.COOKIE)
                        .name("SESSION")
                        .description(
                            "Database-backed Spring Session cookie. Pair with the XSRF-TOKEN "
                                + "cookie echoed as the X-XSRF-TOKEN header for unsafe requests.")))
        .addSecurityItem(new SecurityRequirement().addList(SESSION_COOKIE_SCHEME));
  }
}
