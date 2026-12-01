package com.example.chat_client.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Metadata shown at the top of Swagger UI (title, version, description).
 *
 * No server URL is set on purpose: springdoc derives it from the incoming request (and X-Forwarded-* headers
 * behind a proxy / ingress), so "Try it out" works on any host or environment without changes.
 * This is also the place to add a security scheme (e.g. JWT bearer) once authentication is added.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI chatClientOpenApi(@Value("${app.api.title:${spring.application.name}}") String title,
                                     @Value("${app.api.version:v1}") String version,
                                     @Value("${app.api.description:}") String description) {
        return new OpenAPI().info(new Info().title(title).version(version).description(description));
    }
}
