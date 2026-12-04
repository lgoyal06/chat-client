package com.example.chat_client.controller;

import com.example.chat_client.redis.ReferenceDataSync;
import com.example.chat_client.dto.IntentInfo;
import com.example.chat_client.review.IntentReviewItem;
import com.example.chat_client.review.IntentReviewPage;
import com.example.chat_client.review.IntentReviewService;
import com.example.chat_client.review.ExamplePage;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Admin "Supported intents": read-only list of intents and their examples, plus the review queue of questions that
 * routing almost matched. Approving a question is the only way to add an intent example.
 */
@Slf4j
@Tag(name = "Intent review", description = "Improve intent routing from near-miss questions")
@RestController
@RequestMapping("/api/intent-review")
public class IntentReviewController {

    /** Body of add-example / reject. reviewedBy comes from the UI until the backend has real authentication. */
    public record ReviewRequest(String intent, String exampleText, String reviewedBy) { }

    /** Result of add-example: the updated row and whether every node was told to reload. */
    public record AddResult(IntentReviewItem item, boolean reloadPublished, long nodesNotified) { }

    private final IntentReviewService service;
    private final ReferenceDataSync sync;

    public IntentReviewController(IntentReviewService service, ReferenceDataSync sync) {
        this.service = service;
        this.sync = sync;
    }

    @Operation(summary = "Questions still to review (status NEW), highest score first; page is 0-based, size 25, 50 or 100")
    @GetMapping
    public IntentReviewPage pending(@RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "25") int size) {
        long start = System.currentTimeMillis();
        IntentReviewPage p = service.pending(page, size);
        log.info("GET /api/intent-review page={} size={} returned={} total={} took={}ms",
                page, size, p.items().size(), p.total(), System.currentTimeMillis() - start);
        return p;
    }

    @Operation(summary = "Rejected questions, most recently reviewed first; page is 0-based, size 25, 50 or 100")
    @GetMapping("/rejected")
    public IntentReviewPage rejected(@RequestParam(defaultValue = "0") int page,
                                     @RequestParam(defaultValue = "25") int size) {
        return service.rejected(page, size);
    }

    @Operation(summary = "Number of review items per status")
    @GetMapping("/counts")
    public Map<String, Integer> counts() {
        return service.counts();
    }

    @Operation(summary = "Read-only: active intent examples, newest first; page is 0-based, size 25, 50 or 100")
    @GetMapping("/supported")
    public ExamplePage supported(@RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "25") int size) {
        return service.examples(page, size);
    }

    @Operation(summary = "Intents a question can be tagged with")
    @GetMapping("/intents")
    public List<IntentInfo> intents() {
        return service.taggableIntents();
    }

    @Operation(summary = "Approve: tag with an intent and add it (optionally edited) to intent_example; all nodes reload")
    @PostMapping("/{id}/add-example")
    public AddResult addExample(@PathVariable long id, @RequestBody ReviewRequest req) {
        log.info("START POST /api/intent-review/{}/add-example intent={}", id, req.intent());
        IntentReviewItem item = service.addExample(id, req.intent(), req.exampleText(), req.reviewedBy());
        ReferenceDataSync.ReloadResult r = sync.reloadEverywhere();       // after commit: nodes see the new row
        log.info("END POST /api/intent-review/{}/add-example reloadPublished={} nodesNotified={}", id, r.published(), r.nodesNotified());
        return new AddResult(item, r.published(), r.nodesNotified());
    }

    @Operation(summary = "Reject the question (not a useful example)")
    @PostMapping("/{id}/reject")
    public IntentReviewItem reject(@PathVariable long id, @RequestBody(required = false) ReviewRequest req) {
        log.info("POST /api/intent-review/{}/reject", id);
        return service.reject(id, req == null ? null : req.reviewedBy());
    }
}
