package com.example.chat_client.dto;

import com.example.chat_client.enums.LLMProviders;

import jakarta.validation.constraints.*;

/**
 * Request body for creating / updating an LLM configuration.
 * Temperature range is validated per provider in LlmConfigService (rules come from application.properties).
 */
public record LLMSettings(
        @NotNull LLMProviders provider,
        @NotBlank @Size(max = 100) String modelName,     // max length matches the llm_config.model_name column
        Double temperature,                              // optional
        @Positive Integer maxTokens                      // optional
) {}
