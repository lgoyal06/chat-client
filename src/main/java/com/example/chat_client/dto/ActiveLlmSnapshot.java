package com.example.chat_client.dto;

import com.example.chat_client.entity.LlmConfig;
import com.example.chat_client.entity.LlmModel;
import com.example.chat_client.enums.LLMProviders;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The active configuration as every node uses it: built from MySQL (llm_config + llm_model), cached in Redis
 * (one hash) and held in memory. Only values that are set AND allowed by the model are kept (null = not sent).
 * maxTokens is never null: configuration value, else the model's default.
 */
public record ActiveLlmSnapshot(Long configId, String configName, LLMProviders provider, String modelName,
                                Integer maxTokens, String maxTokensParam,
                                Double temperature, Double topP, Integer topK, String stopWords,
                                Double presencePenalty, Double frequencyPenalty,
                                boolean thinkingOn, Integer thinkingBudget, String reasoningEffort) {

    public static ActiveLlmSnapshot of(LlmConfig c) {
        LlmModel m = c.getModel();
        return new ActiveLlmSnapshot(c.getId(), c.getConfigName(),
                LLMProviders.valueOf(c.getProvider().getProviderCode()), m.getModelCode(),
                c.getMaxTokens() != null ? c.getMaxTokens() : m.getDefaultMaxTokens(), m.getMaxTokensParam(),
                m.isTemperatureAllowed() ? c.getTemperature() : null,
                m.isTopPAllowed() ? c.getTopP() : null,
                m.isTopKAllowed() ? c.getTopK() : null,
                m.isStopWordsAllowed() ? c.getStopWords() : null,
                m.isPenaltyAllowed() ? c.getPresencePenalty() : null,
                m.isPenaltyAllowed() ? c.getFrequencyPenalty() : null,
                m.isThinkingAllowed() && c.isThinkingOn(),
                m.isThinkingAllowed() && c.isThinkingOn() ? c.getThinkingBudget() : null,
                m.isReasoningEffortAllowed() ? c.getReasoningEffort() : null);
    }

    /** A fixed model with only a token limit (e.g. the small extraction model); used for usage records. */
    public static ActiveLlmSnapshot forModel(LLMProviders provider, String modelCode, int maxTokens) {
        return new ActiveLlmSnapshot(null, null, provider, modelCode, maxTokens, null,
                null, null, null, null, null, null, false, null, null);
    }

    public String describe() {
        return provider + "/" + modelName + " (config=" + configName + ", id=" + configId + ")";
    }

    public Map<String, String> toRedisHash() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("configId", s(configId));
        h.put("configName", s(configName));
        h.put("provider", provider.name());
        h.put("modelName", modelName);
        h.put("maxTokens", s(maxTokens));
        h.put("maxTokensParam", s(maxTokensParam));
        h.put("temperature", s(temperature));
        h.put("topP", s(topP));
        h.put("topK", s(topK));
        h.put("stopWords", s(stopWords));
        h.put("presencePenalty", s(presencePenalty));
        h.put("frequencyPenalty", s(frequencyPenalty));
        h.put("thinkingOn", String.valueOf(thinkingOn));
        h.put("thinkingBudget", s(thinkingBudget));
        h.put("reasoningEffort", s(reasoningEffort));
        return h;
    }

    /** Empty if the hash is missing or incomplete (treated as "not in Redis"; the node then reads MySQL). */
    public static Optional<ActiveLlmSnapshot> fromRedisHash(Map<Object, Object> h) {
        if (h == null || blank(h, "configId") || blank(h, "provider") || blank(h, "modelName") || blank(h, "maxTokens"))
            return Optional.empty();
        return Optional.of(new ActiveLlmSnapshot(
                Long.valueOf(str(h, "configId")), str(h, "configName"),
                LLMProviders.valueOf(str(h, "provider")), str(h, "modelName"),
                Integer.valueOf(str(h, "maxTokens")), str(h, "maxTokensParam"),
                dbl(h, "temperature"), dbl(h, "topP"), intg(h, "topK"), str(h, "stopWords"),
                dbl(h, "presencePenalty"), dbl(h, "frequencyPenalty"),
                Boolean.parseBoolean(String.valueOf(h.get("thinkingOn"))), intg(h, "thinkingBudget"),
                str(h, "reasoningEffort")));
    }

    private static String s(Object v) { return v == null ? "" : v.toString(); }
    private static String str(Map<Object, Object> h, String k) { return blank(h, k) ? null : String.valueOf(h.get(k)); }
    private static Double dbl(Map<Object, Object> h, String k) { return blank(h, k) ? null : Double.valueOf(str(h, k)); }
    private static Integer intg(Map<Object, Object> h, String k) { return blank(h, k) ? null : Integer.valueOf(str(h, k)); }
    private static boolean blank(Map<Object, Object> h, String k) {
        Object v = h.get(k);
        return v == null || v.toString().isBlank();
    }
}
