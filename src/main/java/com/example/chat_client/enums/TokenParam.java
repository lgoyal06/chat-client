package com.example.chat_client.enums;

import java.util.Arrays;

/** Which request parameter carries the output-token limit for a model (stored in llm_model.token_param). */
public enum TokenParam {
    MAX_TOKENS("max_tokens"),
    MAX_COMPLETION_TOKENS("max_completion_tokens");

    private final String apiName;

    TokenParam(String apiName) { this.apiName = apiName; }

    public String apiName() { return apiName; }

    public static TokenParam fromApiName(String value) {
        return Arrays.stream(values()).filter(t -> t.apiName.equalsIgnoreCase(value) || t.name().equalsIgnoreCase(value))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown token_param: " + value));
    }
}
