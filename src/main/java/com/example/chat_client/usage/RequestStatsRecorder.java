package com.example.chat_client.usage;

import com.example.chat_client.cascade.AnswerSource;
import com.example.chat_client.cascade.ChatAnswer;
import com.example.chat_client.correlation.CorrelationId;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Writes one row per customer question into chat_request: who served it, intent, LLM calls, tokens used and
 * tokens saved compared with sending it to the main LLM, time taken. In the background on a virtual thread:
 * never slows down or fails a reply. Rows older than 90 days are deleted by the MySQL event ev_analytics_cleanup.
 *
 * tokens_saved for requests NOT served by the main LLM is an estimate:
 *   input  = local token count of system prompt + chat history + question (what LlmRouter would have sent)
 *   output = running average of the main LLM's real answer sizes (starts at app.stats.default-output-tokens)
 * For requests the main LLM served it is 0 minus the extra calls (e.g. the time extraction), i.e. usually 0 or less.
 */
@Slf4j
@Component
public class RequestStatsRecorder {

    private static final String INSERT = """
            INSERT INTO chat_request (request_id, conversation_id, node_id, served_by, intent_id, intent_score,
                                      llm_calls, tokens_used, tokens_saved, latency_ms)
            VALUES (?, ?, ?, ?, (SELECT id FROM intent WHERE intent_code = ?), ?, ?, ?, ?, ?)
            """;
    /** Weight of the newest answer in the running average (about the last 20 answers count). */
    private static final double AVG_WEIGHT = 0.05;

    private final JdbcTemplate jdbc;
    private final String nodeId;
    private final TokenCountEstimator estimator = new JTokkitTokenCountEstimator();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicReference<Double> avgOutputTokens;

    public RequestStatsRecorder(JdbcTemplate jdbc, @Value("${app.node-id}") String nodeId,
                                @Value("${app.stats.default-output-tokens}") double defaultOutputTokens) {
        this.jdbc = jdbc;
        this.nodeId = nodeId;
        this.avgOutputTokens = new AtomicReference<>(defaultOutputTokens);
    }

    /**
     * @param systemPrompt the system prompt the main LLM would get (only used when it did not serve the request)
     * @param history      chat history at the start of the request
     */
    public void record(String conversationId, String question, List<Message> history, String systemPrompt,
                       ChatAnswer answer, RequestUsage.Totals used, long latencyMs) {
        boolean llmServed = answer.source() == AnswerSource.LLM;
        if (llmServed && used.chatOutput > 0)                  // learn the real answer size
            avgOutputTokens.updateAndGet(avg -> avg + AVG_WEIGHT * (used.chatOutput - avg));
        int avgOut = (int) Math.round(avgOutputTokens.get());
        String cid = CorrelationId.current();

        executor.execute(() -> CorrelationId.runWith(cid, () -> {
            try {
                int fullLlm = llmServed
                        ? used.chatInput + used.chatOutput
                        : estimate(systemPrompt) + history.stream().mapToInt(m -> estimate(m.getText())).sum()
                          + estimate(question) + avgOut;
                int saved = fullLlm - used.tokens;
                Double score = answer.intent() == null ? null : Math.round(answer.score() * 10_000) / 10_000.0;
                jdbc.update(INSERT, TokenUsageRecorder.requestId(cid, conversationId), conversationId, nodeId,
                        answer.source().name(), answer.intent() == null ? null : answer.intent().name(), score,
                        used.calls, used.tokens, saved, (int) Math.min(latencyMs, Integer.MAX_VALUE));
                log.info("Request stats recorded: servedBy={} llmCalls={} tokensUsed={} fullLlmTokens={}{} saved={}",
                        answer.source(), used.calls, used.tokens, fullLlm, llmServed ? "" : "(est.)", saved);
            } catch (RuntimeException ex) {
                log.warn("Request stats NOT recorded for conversationId={}: {}", conversationId, ex.toString());
            }
        }));
    }

    private int estimate(String text) {
        return text == null || text.isEmpty() ? 0 : estimator.estimate(text);
    }

    @PreDestroy
    void shutdown() {
        executor.close();
    }
}
