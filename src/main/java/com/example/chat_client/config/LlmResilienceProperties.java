package com.example.chat_client.config;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Tunables for LLM call resilience (app.llm.resilience.* in application.properties).
 * No defaults in code: every value must be configured, otherwise the application fails to start (validated).
 */
@Validated
@ConfigurationProperties(prefix = "app.llm.resilience")
public record LlmResilienceProperties(
        @NotNull Duration timeout,
        @NotNull Integer maxAttempts,
        @NotNull Duration initialBackoff,
        @NotNull Double backoffMultiplier,
        @NotNull Double backoffJitter,
        @NotNull Integer cbSlidingWindowSize,
        @NotNull Integer cbMinimumCalls,
        @NotNull Float cbFailureRateThreshold,
        @NotNull Duration cbSlowCallThreshold,
        @NotNull Float cbSlowCallRateThreshold,
        @NotNull Duration cbOpenStateWait,
        @NotNull Integer cbHalfOpenCalls,
        @NotNull Integer bulkheadMaxConcurrentCalls,
        @NotNull Duration bulkheadMaxWait) { }
