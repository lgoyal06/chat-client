package com.example.chat_client.review;

import java.util.List;

/** One page of questions still to review (status NEW). page is 0-based. */
public record IntentReviewPage(List<IntentReviewItem> items, long total, int page, int size) { }
