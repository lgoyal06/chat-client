package com.example.chat_client.dto;

import com.example.chat_client.entity.LlmConfig;
import com.example.chat_client.entity.LlmModel;
import com.example.chat_client.enums.LLMProviders;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The active LLM configuration plus its model's request rules (from llm_model).
 * Built from the DB, cached in Redis (one hash) and held in each node's memory.
 * Two snapshots are the same when all fields are equal.
 */
public record ActiveLlmSnapshot(Long configId, LLMProviders provider, String modelName,
                                Double temperature, Integer maxTokens,
                                boolean supportsTemperature, String tokenParam) {

    /** Configuration + catalogue row. Max tokens falls back to the model's default. */
    public static ActiveLlmSnapshot of(LlmConfig c, Optional<LlmModel> model) {
        Integer maxTokens = c.getMaxTokens() != null ? c.getMaxTokens()
                : model.map(LlmModel::getDefaultMaxTokens).orElse(null);
        return new ActiveLlmSnapshot(c.getId(), c.getProvider(), c.getModelName(), c.getTemperature(), maxTokens,
                model.map(LlmModel::isSupportsTemperature).orElse(false),
                model.map(LlmModel::getTokenParam).orElse(""));
    }

    public String describe() {
        return provider + "/" + modelName + " (configId=" + configId + ")";
    }

    public Map<String, String> toRedisHash() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("configId", String.valueOf(configId));
        h.put("provider", provider.name());
        h.put("modelName", modelName);
        h.put("temperature", temperature == null ? "" : temperature.toString());
        h.put("maxTokens", maxTokens == null ? "" : maxTokens.toString());
        h.put("supportsTemperature", String.valueOf(supportsTemperature));
        h.put("tokenParam", tokenParam == null ? "" : tokenParam);
        return h;
    }

    /** Empty if the hash is missing or incomplete (treated as "not in Redis"). */
    public static Optional<ActiveLlmSnapshot> fromRedisHash(Map<Object, Object> h) {
        if (h == null || blank(h, "configId") || blank(h, "provider") || blank(h, "modelName")) return Optional.empty();
        return Optional.of(new ActiveLlmSnapshot(
                Long.valueOf(str(h, "configId")),
                LLMProviders.valueOf(str(h, "provider")),
                str(h, "modelName"),
                blank(h, "temperature") ? null : Double.valueOf(str(h, "temperature")),
                blank(h, "maxTokens") ? null : Integer.valueOf(str(h, "maxTokens")),
                Boolean.parseBoolean(String.valueOf(h.get("supportsTemperature"))),
                blank(h, "tokenParam") ? "" : str(h, "tokenParam")));
    }

    private static String str(Map<Object, Object> h, String k) { return String.valueOf(h.get(k)); }

    private static boolean blank(Map<Object, Object> h, String k) {
        Object v = h.get(k);
        return v == null || v.toString().isBlank();
    }
}
