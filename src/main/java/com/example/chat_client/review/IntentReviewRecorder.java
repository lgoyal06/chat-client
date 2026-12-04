package com.example.chat_client.review;

import com.example.chat_client.cascade.IntentRouter;
import com.example.chat_client.correlation.CorrelationId;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Captures intent-routing near-misses for review by the business team (table intent_review).
 * A near-miss = routing returned OTHER (the main LLM answered) although the best score was at least
 * app.intent-review.min-score: either just below the threshold, or above it but too close to a second intent
 * (margin). One more example would probably have routed it.
 *
 * Privacy: digit runs (phone numbers, PNRs, booking ids) are masked; rows older than 30 days are deleted by the
 * MySQL event ev_intent_review_cleanup (changeset 014), not by the application.
 * Load: written in the background; at most app.intent-review.max-per-minute rows per node per minute.
 */
@Slf4j
@Component
public class IntentReviewRecorder {

    private static final String INSERT = """
            INSERT INTO intent_review (request_id, question_text, top_intent_id, top_score, second_intent_id, second_score)
            VALUES (?, ?, (SELECT id FROM intent WHERE intent_code = ?), ?, (SELECT id FROM intent WHERE intent_code = ?), ?)
            """;

    private final JdbcTemplate jdbc;
    private final double minScore;
    private final int maxPerMinute;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicLong windowMinute = new AtomicLong();
    private final AtomicInteger inWindow = new AtomicInteger();

    public IntentReviewRecorder(JdbcTemplate jdbc,
                                @Value("${app.intent-review.min-score}") double minScore,
                                @Value("${app.intent-review.max-per-minute}") int maxPerMinute) {
        this.jdbc = jdbc;
        this.minScore = minScore;
        this.maxPerMinute = maxPerMinute;
    }

    /** Records the question if the route is a near-miss; returns true if it was queued for review. */
    public boolean recordIfNearMiss(String conversationId, String question, IntentRouter.Route route) {
        if (route.intent() != com.example.chat_client.cascade.Intent.OTHER || route.top() == null) return false;
        if (route.score() < minScore) return false;
        if (!withinRate()) {
            log.debug("Intent review: rate cap reached, near-miss not stored");
            return false;
        }
        String masked = mask(question);
        String cid = CorrelationId.current();
        executor.execute(() -> CorrelationId.runWith(cid, () -> {
            try {
                jdbc.update(INSERT, cid, masked, route.top().name(), round(route.score()),
                        route.second() == null ? null : route.second().name(),
                        route.second() == null ? null : round(route.secondScore()));
                log.info("Intent review: near-miss stored (nearest={} score={})", route.top(), round(route.score()));
            } catch (RuntimeException e) {
                log.warn("Intent review: near-miss NOT stored: {}", e.toString());
            }
        }));
        return true;
    }

    /** Replaces every run of digits with '#': "PNR 4521873, 10 hours" -> "PNR #, # hours". */
    static String mask(String text) {
        String t = text.replaceAll("\\d+", "#").strip();
        return t.length() > 1000 ? t.substring(0, 1000) : t;
    }

    private boolean withinRate() {
        long minute = System.currentTimeMillis() / 60_000;
        if (windowMinute.getAndSet(minute) != minute) inWindow.set(0);
        return inWindow.incrementAndGet() <= maxPerMinute;
    }

    private static double round(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }

    @PreDestroy
    void shutdown() {
        executor.close();
    }
}
