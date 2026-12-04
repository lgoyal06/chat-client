package com.example.chat_client.review;

import java.time.LocalDateTime;

/** One row of intent_review as shown on the admin page. Intents are intent codes (names come from GET /intents). */
public record IntentReviewItem(
        Long id,
        String questionText,
        String topIntent,
        double topScore,
        String secondIntent,
        Double secondScore,
        String status,
        String approvedIntent,
        Long approvedExampleId,
        String reviewedBy,
        LocalDateTime reviewedAt,
        LocalDateTime createdAt) { }
