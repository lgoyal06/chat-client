package com.example.chat_client.dto;

import jakarta.validation.constraints.*;

/**
 * Request body of the AI model screen (create / update a configuration).
 * Required: configName, providerId, modelId. Everything else is optional: empty = not sent, the model's default applies.
 * Field rules (allowed by the model, ranges) are checked in LlmConfigService against llm_model.
 */
public record LLMSettings(
        @NotBlank @Size(max = 100) String configName,
        @Size(max = 500) String description,
        @NotNull Long providerId,
        @NotNull Long modelId,
        @Positive Integer maxTokens,
        Double temperature,
        Double topP,
        @Positive Integer topK,
        @Size(max = 500) String stopWords,           // comma-separated
        Double presencePenalty,
        Double frequencyPenalty,
        Boolean thinkingOn,
        @Positive Integer thinkingBudget,
        @Pattern(regexp = "low|medium|high") String reasoningEffort,
        @Size(max = 100) String updatedBy            // sent by the UI until the backend has real authentication
) {}
