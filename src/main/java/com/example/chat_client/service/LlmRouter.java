package com.example.chat_client.service;

import com.example.chat_client.dto.ActiveLlmSnapshot;
import com.example.chat_client.enums.LLMProviders;
import com.example.chat_client.enums.TokenParam;
import com.example.chat_client.memory.ConversationHistory;
import com.example.chat_client.cascade.Hashing;
import com.example.chat_client.refund.RefundRules;
import com.example.chat_client.resilience.LlmResilience;
import com.example.chat_client.usage.TokenUsageRecorder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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

    /** Chat history per conversation (last N messages). */
    private final ConversationHistory memory;
    /** Records each call's token usage (table llm_call), in the background. */
    private final TokenUsageRecorder usageRecorder;
    /** System prompt template (app.chat.system-prompt) with {today} and {policy} placeholders. */
    private final String systemTemplate;
    /** Refund policy (table refund_rule); its text goes into the system prompt, so LLM and rule engine agree. */
    private final RefundRules refundRules;

    public LlmRouter(AnthropicChatModel anthropic, OpenAiChatModel openAi, LlmResilience resilience,
                     ConversationHistory memory,
                     TokenUsageRecorder usageRecorder,
                     RefundRules refundRules,
                     @Value("${app.llm.default-max-tokens}") int defaultMaxTokens,
                     @Value("${app.chat.system-prompt}") Resource systemPrompt) {
        this.models = Map.of(LLMProviders.ANTHROPIC, anthropic, LLMProviders.OPENAI, openAi);
        this.resilience = resilience;
        this.memory = memory;
        this.usageRecorder = usageRecorder;
        this.defaultMaxTokens = defaultMaxTokens;
        this.systemTemplate = read(systemPrompt);     // read once at startup, not per request
        this.refundRules = refundRules;
    }

    private static String read(Resource resource) {
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read prompt file " + resource, e);   // fail fast at startup
        }
    }

    /**
     * Hot path: memory + one LLM call; no DB / Redis access.
     * Prompt = system message (rules + refund policy + today) + this chat's history + the new question.
     */
    public String ask(String conversationId, String userPrompt) {
        ActiveLlm a = active.get();
        if (a == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "No active LLM configuration loaded on this node yet");
        ActiveLlmSnapshot s = a.snapshot();

        // 1. System message: rules + refund policy + today's date
        SystemMessage system = new SystemMessage(systemText());

        // 2. History of this chat (oldest first), then 3. the new question (always last)
        List<Message> history = memory.history(conversationId);
        UserMessage question = new UserMessage(userPrompt);
        List<Message> messages = new ArrayList<>(history.size() + 2);
        messages.add(system);
        messages.addAll(history);
        messages.add(question);

        long start = System.currentTimeMillis();
        // Shows exactly which provider/model served this request (verify model switches here).
        log.info("LLM request  -> provider={} model={} configId={} conversationId={} historyMessages={}",
                s.provider(), s.modelName(), s.configId(), conversationId, history.size());
        Prompt prompt = new Prompt(messages, a.options());   // options pre-built, read-only
        AtomicReference<AssistantMessage> answer = new AtomicReference<>();
        AtomicReference<ChatResponse> raw = new AtomicReference<>();
        // Circuit breaker -> bulkhead -> retry -> timeout, per provider (see LlmResilience).
        String reply = resilience.call(s.provider(), () -> {
            ChatResponse response = a.model().call(prompt);
            // Provider's own id (e.g. Anthropic "msg_..."): links our correlation id to the provider's records.
            String providerResponseId = response.getMetadata() == null ? null : response.getMetadata().getId();
            log.info("LLM provider replied: provider={} providerResponseId={}", s.provider(), providerResponseId);
            raw.set(response);
            AssistantMessage out = ChatResponses.answer(response);   // the text, not a thinking block
            answer.set(out);
            return out.getText();
        });

        // 4. Remember both sides, only after a successful reply (a failed call leaves the history unchanged)
        memory.add(conversationId, question, answer.get());
        // 5. Token usage of this call -> llm_call row (background; never fails the reply)
        usageRecorder.record(TokenUsageRecorder.ANSWER, conversationId, s, system.getText(), history, userPrompt, raw.get(),
                System.currentTimeMillis() - start);

        log.info("LLM response <- provider={} model={} conversationId={} took={}ms",
                s.provider(), s.modelName(), conversationId, System.currentTimeMillis() - start);
        return reply;
    }

    /** The system prompt as it is sent now (rules + refund policy + today); also used to estimate savings. */
    public String systemText() {
        return systemTemplate
                .replace("{today}", LocalDate.now().toString())
                .replace("{policy}", refundRules.current().policyText());
    }

    /** Active provider:model, or "none"; part of the answer-cache version (LLM answers depend on the model). */
    public String activeModel() {
        ActiveLlm a = active.get();
        return a == null ? "none" : a.snapshot().provider() + ":" + a.snapshot().modelName();
    }

    /** Version of the system prompt template; part of the answer-cache version. */
    public String promptVersion() {
        return Hashing.sha256(systemTemplate).substring(0, 12);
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
        // Only values that are set AND allowed by the model are in the snapshot (see ActiveLlmSnapshot.of).
        int maxTokens = s.maxTokens() != null ? s.maxTokens() : defaultMaxTokens;
        List<String> stop = s.stopWords() == null || s.stopWords().isBlank() ? null
                : java.util.Arrays.stream(s.stopWords().split(",")).map(String::strip).filter(w -> !w.isEmpty()).toList();
        return switch (s.provider()) {
            case ANTHROPIC -> {
                var b = AnthropicChatOptions.builder();       // un-chained: keeps the concrete builder type
                b.model(s.modelName());
                b.maxTokens(maxTokens);                         // Anthropic: always max_tokens (required)
                // Spring AI 2.1 (Anthropic SDK): temperature / topP / topK are deprecated and dropped before the
                // request is sent, so they are not set here (llm_model does not allow them for Claude models).
                if (stop != null) b.stopSequences(stop);
                if (s.thinkingOn() && s.thinkingBudget() != null)
                    b.thinkingEnabled(s.thinkingBudget().longValue());   // extended thinking with a token budget
                yield b.build();
            }
            case OPENAI -> {
                TokenParam tokenParam = s.maxTokensParam() == null || s.maxTokensParam().isBlank()
                        ? TokenParam.MAX_COMPLETION_TOKENS
                        : TokenParam.fromApiName(s.maxTokensParam());
                var b = OpenAiChatOptions.builder();
                b.model(s.modelName());
                if (tokenParam == TokenParam.MAX_TOKENS) b.maxTokens(maxTokens);
                else b.maxCompletionTokens(maxTokens);
                if (s.temperature() != null) b.temperature(s.temperature());
                if (s.topP() != null) b.topP(s.topP());
                if (stop != null) b.stop(stop);
                if (s.presencePenalty() != null) b.presencePenalty(s.presencePenalty());
                if (s.frequencyPenalty() != null) b.frequencyPenalty(s.frequencyPenalty());
                if (s.reasoningEffort() != null) b.reasoningEffort(s.reasoningEffort());
                yield b.build();
            }
        };
    }
}
