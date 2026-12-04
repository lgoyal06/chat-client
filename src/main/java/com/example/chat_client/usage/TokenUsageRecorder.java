package com.example.chat_client.usage;

import com.example.chat_client.correlation.CorrelationId;
import com.example.chat_client.dto.ActiveLlmSnapshot;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Writes one row per LLM call into llm_call: purpose, model, configuration, exact token counts from the provider,
 * finish reason and latency. Linked to the customer question by request_id (= correlation id; chat_request).
 *
 * Runs in the background on a virtual thread: recording never slows down or fails a chat reply; if the DB is
 * unavailable the error is logged. Rows older than 90 days are deleted by the MySQL event ev_analytics_cleanup.
 */
@Slf4j
@Component
public class TokenUsageRecorder {

    /** purpose values (CHECK constraint on llm_call.purpose). */
    public static final String ANSWER = "ANSWER";
    public static final String TIME_EXTRACTION = "TIME_EXTRACTION";

    private static final String INSERT = """
            INSERT INTO llm_call (request_id, purpose, model_id, config_id, input_tokens, output_tokens, total_tokens,
                                  finish_reason, latency_ms)
            VALUES (?, ?, (SELECT m.id FROM llm_model m JOIN llm_provider p ON p.id = m.provider_id
                           WHERE p.provider_code = ? AND m.model_code = ?), ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public TokenUsageRecorder(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Records one successful call, in the background.
     *
     * @param purpose  ANSWER (main LLM) or TIME_EXTRACTION (small model in the refund cascade)
     * @param response the provider's response (token usage, finish reason)
     * The prompt parts are not stored (no personal data in analytics); they are kept in the signature for callers.
     */
    public void record(String purpose, String conversationId, ActiveLlmSnapshot s, String systemPrompt, List<Message> history,
                       String userMessage, ChatResponse response, long latencyMs) {
        int[] t = tokens(response);
        RequestUsage.add(purpose, t[0], t[1], t[2]);   // per-request totals (savings stats)
        String finishReason = response == null || response.getResult() == null || response.getResult().getMetadata() == null
                ? null : response.getResult().getMetadata().getFinishReason();
        String cid = CorrelationId.current();
        executor.execute(() -> CorrelationId.runWith(cid, () -> {
            try {
                jdbc.update(INSERT, requestId(cid, conversationId), purpose, s.provider().name(), s.modelName(),
                        s.configId(), t[0], t[1], t[2], shorten(finishReason, 30), (int) Math.min(latencyMs, Integer.MAX_VALUE));
                log.info("LLM call recorded: purpose={} model={} input={} output={} total={} finish={} took={}ms",
                        purpose, s.modelName(), t[0], t[1], t[2], finishReason, latencyMs);
            } catch (RuntimeException e) {
                log.warn("LLM call NOT recorded for conversationId={}: {}", conversationId, e.toString());
            }
        }));
    }

    /** request_id is the correlation id; outside a request (none set) the conversation id keeps the row linkable. */
    static String requestId(String correlationId, String conversationId) {
        return correlationId != null && !correlationId.isBlank() ? correlationId : "conv:" + conversationId;
    }

    /** Exact token counts reported by the provider: input, output, total (0 if missing). */
    static int[] tokens(ChatResponse response) {
        Usage usage = response == null || response.getMetadata() == null ? null : response.getMetadata().getUsage();
        int in = usage == null || usage.getPromptTokens() == null ? 0 : usage.getPromptTokens();
        int out = usage == null || usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();
        int total = usage == null || usage.getTotalTokens() == null ? in + out : usage.getTotalTokens();
        return new int[] {in, out, total};
    }

    private static String shorten(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    @PreDestroy
    void shutdown() {
        executor.close();   // waits for pending writes on shutdown
    }
}
