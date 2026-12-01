package com.example.chat_client.service;

import lombok.extern.slf4j.Slf4j;
import com.example.chat_client.dto.ActiveLlmSnapshot;
import com.example.chat_client.enums.LLMProviders;
import com.example.chat_client.enums.TokenParam;
import com.example.chat_client.resilience.LlmResilience;

import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Routes prompts to the active LLM held in this node's memory.
 *
 * The model + options are pre-built and kept in an AtomicReference. They are replaced only through
 * {@link #apply(ActiveLlmSnapshot)}, which ActiveLlmRedisSync calls at startup, after a local change,
 * on a Redis pub/sub message, or from the periodic check.
 * The request path does no DB or Redis access; the LLM call itself is wrapped by LlmResilience.
 */
@Slf4j
@Service
public class LlmRouter {


    /** Immutable, pre-built state used by every chat request. */
    private record ActiveLlm(ActiveLlmSnapshot snapshot, ChatModel model, ChatOptions options) { }

    private final Map<LLMProviders, ChatModel> models;
    private final LlmResilience resilience;
    private final AtomicReference<ActiveLlm> active = new AtomicReference<>();

    /** Last-resort limit if neither the configuration nor its model has one: app.llm.default-max-tokens. */
    private final int defaultMaxTokens;

    public LlmRouter(AnthropicChatModel anthropic, OpenAiChatModel openAi, LlmResilience resilience,
                     @Value("${app.llm.default-max-tokens}") int defaultMaxTokens) {
        this.models = Map.of(LLMProviders.ANTHROPIC, anthropic, LLMProviders.OPENAI, openAi);
        this.resilience = resilience;
        this.defaultMaxTokens = defaultMaxTokens;
    }

    /** Hot path: one volatile read, no DB / Redis call, no object rebuilding. */
    public String ask(String userPrompt) {
        ActiveLlm a = active.get();
        if (a == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No active LLM configuration loaded on this node yet");
        ActiveLlmSnapshot s = a.snapshot();
        long start = System.currentTimeMillis();
        // Shows exactly which provider/model served this request (verify model switches here).
        log.info("LLM request  -> provider={} model={} configId={}", s.provider(), s.modelName(), s.configId());
        Prompt prompt = new Prompt(userPrompt, a.options());   // options pre-built, read-only
        // Circuit breaker -> bulkhead -> retry -> timeout, per provider (see LlmResilience).
        String reply = resilience.call(s.provider(), () -> {
            ChatResponse response = a.model().call(prompt);
            // Provider's own id (e.g. Anthropic "msg_..."): links our correlation id to the provider's records.
            String providerResponseId = response.getMetadata() == null ? null : response.getMetadata().getId();
            log.info("LLM provider replied: provider={} providerResponseId={}", s.provider(), providerResponseId);
            return response.getResult().getOutput().getText();
        });
        log.info("LLM response <- provider={} model={} took={}ms",
                s.provider(), s.modelName(), System.currentTimeMillis() - start);
        return reply;
    }

    /** Switches this node to {@code s}; does nothing if it is already active. Returns true if switched. */
    public synchronized boolean apply(ActiveLlmSnapshot s) {
        ActiveLlm current = active.get();
        if (current != null && current.snapshot().equals(s)) {
            log.debug("Active LLM unchanged: {}", s.describe());
            return false;
        }
        active.set(new ActiveLlm(s, models.get(s.provider()), optionsFor(s)));
        log.info("Active LLM switched: {} -> {}", current == null ? "none" : current.snapshot().describe(), s.describe());
        return true;
    }

    /**
     * Binds request parameters from the snapshot, i.e. from the model's rules in llm_model:
     *  - temperature only if the model accepts it,
     *  - the output limit under the parameter name the model expects (max_tokens / max_completion_tokens).
     * The provider adapter decides how each parameter is sent; the data decides which ones are sent.
     */
    private ChatOptions optionsFor(ActiveLlmSnapshot s) {
        Double temperature = s.supportsTemperature() ? s.temperature() : null;
        int maxTokens = s.maxTokens() != null ? s.maxTokens() : defaultMaxTokens;
        return switch (s.provider()) {
            case ANTHROPIC -> {
                var b = AnthropicChatOptions.builder();       // un-chained: keeps the concrete builder type
                b.model(s.modelName());
                b.maxTokens(maxTokens);                         // Anthropic: always max_tokens (required)
                if (temperature != null) b.temperature(temperature);
                yield b.build();
            }
            case OPENAI -> {
                TokenParam tokenParam = s.tokenParam() == null || s.tokenParam().isBlank()
                        ? TokenParam.MAX_COMPLETION_TOKENS          // provider standard if the model row is missing
                        : TokenParam.fromApiName(s.tokenParam());
                var b = OpenAiChatOptions.builder();
                b.model(s.modelName());
                if (temperature != null) b.temperature(temperature);
                if (tokenParam == TokenParam.MAX_TOKENS) b.maxTokens(maxTokens);
                else b.maxCompletionTokens(maxTokens);
                yield b.build();
            }
        };
    }
}
