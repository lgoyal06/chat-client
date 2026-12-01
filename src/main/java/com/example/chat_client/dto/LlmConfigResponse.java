package com.example.chat_client.dto;

import com.example.chat_client.entity.LlmConfig;
import com.example.chat_client.enums.LLMProviders;

import java.time.LocalDateTime;

/** API view of an llm_config row (keeps the JPA entity out of the REST contract). */
public record LlmConfigResponse(
        Long id,
        LLMProviders provider,
        String modelName,
        Double temperature,
        Integer maxTokens,
        boolean active,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static LlmConfigResponse from(LlmConfig c) {
        return new LlmConfigResponse(c.getId(), c.getProvider(), c.getModelName(), c.getTemperature(),
                c.getMaxTokens(), c.isActive(), c.getCreatedAt(), c.getUpdatedAt());
    }
}
