package com.example.chat_client.dto;

import com.example.chat_client.entity.LlmConfig;

import java.time.LocalDateTime;

/** API view of an llm_config row, with the provider and model names from the master tables. */
public record LlmConfigResponse(
        Long id, String configName, String description,
        Long providerId, String providerCode, String providerName,
        Long modelId, String modelCode, String modelName,
        Integer maxTokens, Double temperature, Double topP, Integer topK, String stopWords,
        Double presencePenalty, Double frequencyPenalty, boolean thinkingOn, Integer thinkingBudget,
        String reasoningEffort, boolean active,
        String createdBy, String updatedBy, LocalDateTime createdAt, LocalDateTime updatedAt) {

    public static LlmConfigResponse from(LlmConfig c) {
        return new LlmConfigResponse(c.getId(), c.getConfigName(), c.getDescription(),
                c.getProvider().getId(), c.getProvider().getProviderCode(), c.getProvider().getProviderName(),
                c.getModel().getId(), c.getModel().getModelCode(), c.getModel().getModelName(),
                c.getMaxTokens(), c.getTemperature(), c.getTopP(), c.getTopK(), c.getStopWords(),
                c.getPresencePenalty(), c.getFrequencyPenalty(), c.isThinkingOn(), c.getThinkingBudget(),
                c.getReasoningEffort(), c.isActive(),
                c.getCreatedBy(), c.getUpdatedBy(), c.getCreatedAt(), c.getUpdatedAt());
    }
}
