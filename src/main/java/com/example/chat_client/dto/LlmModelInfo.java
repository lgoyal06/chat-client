package com.example.chat_client.dto;

import com.example.chat_client.entity.LlmModel;

/** A model from the master table and what it accepts; the AI model screen shows fields based on this. */
public record LlmModelInfo(Long id, Long providerId, String providerCode, String modelCode, String modelName,
                           int displayOrder, String maxTokensParam, int defaultMaxTokens, Integer maxTokensLimit,
                           boolean temperatureAllowed, Double temperatureMin, Double temperatureMax,
                           boolean topPAllowed, boolean topKAllowed, boolean stopWordsAllowed, boolean penaltyAllowed,
                           boolean thinkingAllowed, Integer thinkingBudgetMax, boolean reasoningEffortAllowed) {

    public static LlmModelInfo from(LlmModel m) {
        return new LlmModelInfo(m.getId(), m.getProvider().getId(), m.getProvider().getProviderCode(),
                m.getModelCode(), m.getModelName(), m.getDisplayOrder(),
                m.getMaxTokensParam(), m.getDefaultMaxTokens(), m.getMaxTokensLimit(),
                m.isTemperatureAllowed(), m.getTemperatureMin(), m.getTemperatureMax(),
                m.isTopPAllowed(), m.isTopKAllowed(), m.isStopWordsAllowed(), m.isPenaltyAllowed(),
                m.isThinkingAllowed(), m.getThinkingBudgetMax(), m.isReasoningEffortAllowed());
    }
}
