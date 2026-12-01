package com.example.chat_client.dto;

import com.example.chat_client.enums.LLMProviders;

import java.util.List;

/** JSON view for GET /api/llm/providers: provider label (code list) + its active models with their rules (llm_model). */
public record LLMProviderInfo(LLMProviders provider, String label, List<LlmModelInfo> models) { }
