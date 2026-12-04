package com.example.chat_client.dto;

import java.util.List;

/** GET /api/llm/providers: a provider from the master table with its enabled models. */
public record LLMProviderInfo(Long id, String providerCode, String providerName, List<LlmModelInfo> models) { }
