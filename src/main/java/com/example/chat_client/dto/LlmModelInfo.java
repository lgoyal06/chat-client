package com.example.chat_client.dto;

import com.example.chat_client.entity.LlmModel;
import com.example.chat_client.enums.LLMProviders;

/** A selectable model and the rules the UI needs (temperature allowed/range, token defaults). */
public record LlmModelInfo(LLMProviders provider, String code, String label, int sortOrder,
                           boolean supportsTemperature, Double minTemperature, Double maxTemperature,
                           String tokenParam, int defaultMaxTokens, Integer maxTokensLimit) {

    public static LlmModelInfo from(LlmModel m) {
        return new LlmModelInfo(m.getProvider(), m.getModelCode(), m.getLabel(), m.getSortOrder(),
                m.isSupportsTemperature(), m.getMinTemperature(), m.getMaxTemperature(),
                m.getTokenParam(), m.getDefaultMaxTokens(), m.getMaxTokensLimit());
    }
}
