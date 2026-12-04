package com.example.chat_client.refund;

import com.example.chat_client.dto.ActiveLlmSnapshot;
import com.example.chat_client.enums.LLMProviders;
import com.example.chat_client.resilience.LlmResilience;
import com.example.chat_client.usage.TokenUsageRecorder;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Reads the departure timing from the customer's messages with a small, fast model that returns JSON.
 * The model only extracts facts; Java validates them and computes the minutes (no date arithmetic in the LLM).
 * Anything invalid or unclear returns {@link TimeExtraction#UNKNOWN}, and the caller asks the customer.
 * Every call is recorded in the llm_call table (table llm_call, purpose TIME_EXTRACTION).
 */
@Slf4j
@Component
public class RefundTimeExtractor {

    static final String PURPOSE = com.example.chat_client.usage.TokenUsageRecorder.TIME_EXTRACTION;
    private static final int MAX_MINUTES = 525_600;              // one year

    private final ChatModel model;
    private final ChatOptions options;
    private final ActiveLlmSnapshot usageInfo;                   // what to record as provider/model in llm_call
    private final LlmResilience resilience;
    private final TokenUsageRecorder usageRecorder;
    private final ObjectMapper json;
    private final String template;

    public RefundTimeExtractor(AnthropicChatModel anthropic, OpenAiChatModel openAi,
                               LlmResilience resilience, TokenUsageRecorder usageRecorder, ObjectMapper json,
                               @Value("${app.refund.extraction.provider}") LLMProviders provider,
                               @Value("${app.refund.extraction.model}") String modelName,
                               @Value("${app.refund.extraction.max-tokens}") int maxTokens,
                               @Value("${app.refund.extraction.prompt}") Resource prompt) {
        this.model = provider == LLMProviders.ANTHROPIC ? anthropic : openAi;
        this.options = provider == LLMProviders.ANTHROPIC ? anthropicOptions(modelName, maxTokens)
                                                          : openAiOptions(modelName, maxTokens);
        this.usageInfo = ActiveLlmSnapshot.forModel(provider, modelName, maxTokens);
        this.resilience = resilience;
        this.usageRecorder = usageRecorder;
        this.json = json;
        try {
            this.template = prompt.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read prompt file " + prompt, e);
        }
    }

    private static ChatOptions anthropicOptions(String modelName, int maxTokens) {
        var b = AnthropicChatOptions.builder();
        b.model(modelName);
        b.maxTokens(maxTokens);
        return b.build();
    }

    private static ChatOptions openAiOptions(String modelName, int maxTokens) {
        var b = OpenAiChatOptions.builder();
        b.model(modelName);
        b.maxCompletionTokens(maxTokens);
        return b.build();
    }

    /** provider:model used for extraction, for logs. */
    public String model() {
        return usageInfo.provider() + ":" + usageInfo.modelName();
    }

    /** Version of the extraction prompt; part of the answer-cache version. */
    public String promptVersion() {
        return com.example.chat_client.cascade.Hashing.sha256(template).substring(0, 12);
    }

    /**
     * @param userMessages the customer's earlier messages in this chat (oldest first), then the current question
     */
    public TimeExtraction extract(String conversationId, List<String> userMessages) {
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES);
        StringBuilder msgs = new StringBuilder();
        for (String m : userMessages) msgs.append("- ").append(m.replace('\n', ' ')).append('\n');
        String text = template.replace("{now}", now.toString()).replace("{messages}", msgs.toString());

        long start = System.currentTimeMillis();
        AtomicReference<ChatResponse> raw = new AtomicReference<>();
        String reply;
        try {
            reply = resilience.call(usageInfo.provider(), () -> {
                ChatResponse r = model.call(new Prompt(List.<Message>of(new UserMessage(text)), options));
                raw.set(r);
                return com.example.chat_client.service.ChatResponses.text(r);   // skips thinking blocks
            });
        } catch (RuntimeException e) {
            log.warn("Refund time extraction failed: {}", e.toString());
            return TimeExtraction.UNKNOWN;
        }
        usageRecorder.record(PURPOSE, conversationId, usageInfo, "", List.of(), text, raw.get(),
                System.currentTimeMillis() - start);

        log.info("Refund time extraction reply: {}",
                reply == null ? "null" : reply.replace('\n', ' ').substring(0, Math.min(300, reply.length())));
        TimeExtraction result = parse(reply, now);
        log.info("Refund time extraction: minutesBefore={} noShow={} relative={}",
                result.minutesBefore(), result.noShow(), result.relative());
        return result;
    }

    /**
     * Validation: tolerant about the JSON shape the model returns (numbers as 360 or 360.0 or "360", booleans as
     * true or "true", dates with or without seconds / zone), strict about the meaning (confident, ranges).
     * Every rejection is logged with its reason.
     */
    TimeExtraction parse(String reply, LocalDateTime now) {
        try {
            String body = reply == null ? "" : reply.strip();
            int from = body.indexOf('{'), to = body.lastIndexOf('}');      // tolerate ```json fences / prose
            if (from < 0 || to <= from) return reject("no JSON object in the reply");
            JsonNode n = json.readTree(body.substring(from, to + 1));

            if (bool(n.path("noShow"))) return new TimeExtraction(null, true, true);
            if (!bool(n.path("confident"))) return reject("model not confident");

            Double minutes = number(n.path("minutesBefore"));
            if (minutes != null) {
                long m = Math.round(minutes);
                return m >= 0 && m <= MAX_MINUTES ? new TimeExtraction((int) m, false, true)
                                                  : reject("minutesBefore out of range: " + m);
            }
            String dep = text(n.path("departure"));
            if (dep != null) {
                LocalDateTime d = dateTime(dep);
                if (d == null) return reject("unreadable departure: " + dep);
                if (d.isAfter(now.plusMinutes(MAX_MINUTES))) return reject("departure too far ahead: " + dep);
                TimeExtraction t = TimeExtraction.fromDeparture(d, now);
                return t.usable() ? t : reject("departure is in the past: " + dep);
            }
            return reject("neither minutesBefore nor departure given");
        } catch (RuntimeException e) {            // bad JSON
            return reject("unparseable reply: " + e.getMessage());
        }
    }

    private static TimeExtraction reject(String reason) {
        log.info("Refund time extraction rejected: {}", reason);
        return TimeExtraction.UNKNOWN;
    }

    private static boolean bool(JsonNode v) {
        if (v == null || v.isMissingNode() || v.isNull()) return false;
        return v.isBoolean() ? v.asBoolean() : "true".equalsIgnoreCase(v.asString().strip());
    }

    private static Double number(JsonNode v) {
        if (v == null || v.isMissingNode() || v.isNull()) return null;
        if (v.isNumber()) return v.asDouble();
        try { String t = v.asString().strip(); return t.isEmpty() ? null : Double.valueOf(t); }
        catch (RuntimeException e) { return null; }
    }

    private static String text(JsonNode v) {
        if (v == null || v.isMissingNode() || v.isNull()) return null;
        String t = v.asString().strip();
        return t.isEmpty() || "null".equalsIgnoreCase(t) ? null : t;
    }

    /** 2026-12-03T22:00, 2026-12-03T22:00:00, 2026-12-03 22:00, with or without +05:30 / Z / [Asia/Kolkata]. */
    static LocalDateTime dateTime(String s) {
        String t = s.strip().replace(' ', 'T');
        try { return java.time.ZonedDateTime.parse(t).withZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime(); }
        catch (RuntimeException ignored) { }
        try { return java.time.OffsetDateTime.parse(t).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime(); }
        catch (RuntimeException ignored) { }
        try { return LocalDateTime.parse(t); }
        catch (RuntimeException ignored) { }
        return null;
    }
}
