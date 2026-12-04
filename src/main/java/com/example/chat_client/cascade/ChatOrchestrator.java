package com.example.chat_client.cascade;

import com.example.chat_client.dto.RefundRuleDto;
import com.example.chat_client.memory.ConversationHistory;
import com.example.chat_client.refund.RefundAnswers;
import com.example.chat_client.refund.RefundRules;
import com.example.chat_client.refund.RefundTimeExtractor;
import com.example.chat_client.refund.TimeExtraction;
import com.example.chat_client.service.LlmRouter;
import com.example.chat_client.review.IntentReviewRecorder;
import com.example.chat_client.usage.RequestStatsRecorder;
import com.example.chat_client.usage.RequestUsage;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Refund cascade, cheapest step first:
 *   1. cache     - same question answered before under the same policy version (first message of a chat only)
 *   2. classify  - intent by embedding similarity (IntentRouter)
 *   3. calculate - templates and refund rules; the time is read by a small LLM and validated in Java
 *   4. LLM       - everything else, with the full system prompt and chat history (LlmRouter)
 * Every step fails "downwards": if a step cannot answer safely, the next one does; the LLM is the last resort.
 */
@Slf4j
@Service
public class ChatOrchestrator {

    /** Earlier customer messages given to the extractor (the timing is often stated one message before). */
    private static final int EXTRACTION_HISTORY = 4;

    private final AnswerCache cache;
    private final IntentRouter intents;
    private final RefundRules rules;
    private final RefundAnswers answers;
    private final RefundTimeExtractor extractor;
    private final LlmRouter llm;
    private final ConversationHistory memory;
    private final List<String> skipIfContains;
    private final RequestStatsRecorder stats;
    private final IntentReviewRecorder review;

    public ChatOrchestrator(AnswerCache cache, IntentRouter intents, RefundRules rules, RefundAnswers answers,
                            RefundTimeExtractor extractor, LlmRouter llm, ConversationHistory memory,
                            RequestStatsRecorder stats, IntentReviewRecorder review,
                            @Value("${app.answer-cache.skip-if-contains}") String skipIfContains) {
        this.cache = cache;
        this.intents = intents;
        this.rules = rules;
        this.answers = answers;
        this.extractor = extractor;
        this.llm = llm;
        this.memory = memory;
        this.stats = stats;
        this.review = review;
        this.skipIfContains = Arrays.stream(skipIfContains.split("\\|"))
                .map(String::strip).filter(x -> !x.isEmpty()).map(x -> x.toLowerCase(Locale.ROOT)).toList();
    }

    /** A step's answer and whether it may be cached (false if it depends on today's date or the chat). */
    private record Step(ChatAnswer answer, boolean cacheable) { }

    public ChatAnswer answer(String conversationId, String question) {
        long start = System.currentTimeMillis();
        List<Message> history = memory.history(conversationId);
        ChatAnswer a;
        RequestUsage.open();                                   // collects tokens of every LLM call below
        RequestUsage.Totals used;
        try {
            a = cascade(conversationId, question, history);
        } finally {
            used = RequestUsage.close();
        }
        long took = System.currentTimeMillis() - start;
        // One line per request: who actually served it (node id and correlation id come from the log pattern).
        log.info("SERVED BY {} | intent={} score={} | {} | conversationId={} took={}ms",
                a.source(), a.intent(), Math.round(a.score() * 1000) / 1000.0, a.detail(),
                conversationId, took);
        // Savings stats for analytics (background). System prompt only needed for the estimate.
        stats.record(conversationId, question, history,
                a.source() == AnswerSource.LLM ? "" : llm.systemText(), a, used, took);
        return a;
    }

    private ChatAnswer cascade(String conversationId, String question, List<Message> history) {
        // Only the first message of a chat is cached: later answers may depend on earlier messages.
        boolean standalone = history.isEmpty();
        RefundRules.Snapshot policy = rules.current();
        String version = cacheVersion(policy);

        // 1. Cache
        if (standalone) {
            Optional<AnswerCache.Hit> hit = cache.get(version, question);
            if (hit.isPresent()) return remember(conversationId, question,
                    new ChatAnswer(hit.get().text(), hit.get().level(), Intent.OTHER, 1, "policyVersion=" + version));
        } else {
            log.info("Answer cache: skipped (not the first message of the chat)");
        }

        // 2. Classify
        IntentRouter.Route route = intents.route(question);
        // Answer to our own "when is your departure?" question: keep it on the refund-amount path.
        boolean alreadyAsked = askedForTime(history);
        if (route.intent() == Intent.OTHER && alreadyAsked)
            route = new IntentRouter.Route(Intent.REFUND_AMOUNT, route.score());
        // Almost matched but went to the LLM: queue for the business team to review (Settings > Intent review).
        boolean nearMiss = review.recordIfNearMiss(conversationId, question, route);
        String nearest = route.intent() == Intent.OTHER && route.top() != null
                ? " nearest=" + route.top() + " second=" + route.second() + "@" + Math.round(route.secondScore() * 1000) / 1000.0
                  + (nearMiss ? " queuedForReview" : "")
                : "";
        Intent intent = route.intent();
        double score = route.score();
        String payout = policy.payoutText();

        // 3. Calculate (templates / rules); null = this step cannot answer safely
        Step step = switch (intent) {
            case OUT_OF_SCOPE    -> new Step(new ChatAnswer(answers.outOfScope(), AnswerSource.TEMPLATE, intent, score, "template=out-of-scope"), true);
            case REFUND_TIMELINE -> new Step(new ChatAnswer(answers.timeline(payout), AnswerSource.TEMPLATE, intent, score, "template=timeline"), true);
            case REFUND_METHOD   -> new Step(new ChatAnswer(answers.method(payout), AnswerSource.TEMPLATE, intent, score, "template=method"), true);
            case NO_SHOW         -> policy.noShow()
                    .map(r -> new Step(new ChatAnswer(answers.noShow(r, payout), AnswerSource.RULE, intent, score,
                            "rule=" + r.ruleCode() + " policyVersion=" + policy.version()), true))
                    .orElse(null);
            case REFUND_AMOUNT   -> refundAmount(conversationId, history, question, policy, intent, score, alreadyAsked);
            case OTHER           -> null;
        };

        // 4. LLM (manages chat memory and token usage itself)
        if (step == null) {
            String model = llm.activeModel();
            String text = llm.ask(conversationId, question);
            if (standalone && cacheable(text)) cache.put(version, question, text);
            return new ChatAnswer(text, AnswerSource.LLM, intent, score, "model=" + model + nearest);
        }

        if (standalone && step.cacheable()) cache.put(version, question, step.answer().text());
        return remember(conversationId, question, step.answer());
    }

    private Step refundAmount(String conversationId, List<Message> history, String question,
                              RefundRules.Snapshot policy, Intent intent, double score, boolean alreadyAsked) {
        List<String> earlier = history.stream()
                .filter(m -> m.getMessageType() == MessageType.USER).map(Message::getText).toList();
        List<String> userMessages = new ArrayList<>(earlier.subList(Math.max(0, earlier.size() - EXTRACTION_HISTORY), earlier.size()));
        userMessages.add(question);

        TimeExtraction t = extractor.extract(conversationId, userMessages);
        String extractedBy = "extraction=" + extractor.model();
        if (!t.usable() && alreadyAsked)                       // asked once already: let the LLM handle it
            return null;                                        // (never loop on the same question)
        if (!t.usable())                                       // time unknown or unclear: ask, never guess
            return new Step(new ChatAnswer(answers.askTime(), AnswerSource.CLARIFY, intent, score,
                    extractedBy + " time=unknown"), false);
        if (t.noShow())
            return policy.noShow().map(r -> new Step(new ChatAnswer(answers.noShow(r, policy.payoutText()),
                    AnswerSource.RULE, intent, score,
                    "rule=" + r.ruleCode() + " noShow=true " + extractedBy + " policyVersion=" + policy.version()), true))
                    .orElse(null);
        Optional<RefundRuleDto> rule = policy.forMinutes(t.minutesBefore());
        // "10 hours before" gives the same answer tomorrow (cacheable); "flight tomorrow 6 pm" does not.
        return rule.map(r -> new Step(new ChatAnswer(answers.amount(t.minutesBefore(), r, policy.payoutText()),
                AnswerSource.RULE, intent, score,
                "rule=" + r.ruleCode() + " minutesBefore=" + t.minutesBefore() + " " + extractedBy
                        + " policyVersion=" + policy.version()), t.relative())).orElse(null);
    }

    private boolean askedForTime(List<Message> history) {
        if (history.isEmpty()) return false;
        Message last = history.get(history.size() - 1);
        return last.getMessageType() == MessageType.ASSISTANT && answers.askTime().equals(last.getText());
    }

    private ChatAnswer remember(String conversationId, String question, ChatAnswer a) {
        memory.add(conversationId, new UserMessage(question), new AssistantMessage(a.text()));
        return a;
    }

    private boolean cacheable(String text) {
        if (text == null || text.isBlank()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        return skipIfContains.stream().noneMatch(lower::contains);
    }

    private String cacheVersion(RefundRules.Snapshot policy) {
        return Hashing.sha256(String.join("|", policy.version(), answers.templatesVersion(),
                llm.promptVersion(), extractor.promptVersion(), llm.activeModel())).substring(0, 16);
    }
}
