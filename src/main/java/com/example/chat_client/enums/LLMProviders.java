package com.example.chat_client.enums;

/**
 * Providers this application has client code (an adapter in LlmRouter) for.
 * Labels come from the LLM_PROVIDER code list; models and their request rules from the llm_model table.
 */
public enum LLMProviders {
    ANTHROPIC,
    OPENAI
}
