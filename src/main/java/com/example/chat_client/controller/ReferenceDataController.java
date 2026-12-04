package com.example.chat_client.controller;

import com.example.chat_client.redis.ReferenceDataSync;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin: apply edits made directly in the refund_rule / intent_example tables on every node. */
@Slf4j
@Tag(name = "Reference data", description = "Reload refund rules and intent examples on all nodes")
@RestController
@RequestMapping("/api/reference-data")
public class ReferenceDataController {

    private final ReferenceDataSync sync;

    public ReferenceDataController(ReferenceDataSync sync) {
        this.sync = sync;
    }

    @Operation(summary = "Call after editing refund_rule or intent_example: every node reloads them (Redis pub/sub)")
    @PostMapping("/reload")
    public ReferenceDataSync.ReloadResult reload() {
        long start = System.currentTimeMillis();
        log.info("START POST /api/reference-data/reload");
        ReferenceDataSync.ReloadResult r = sync.reloadEverywhere();
        log.info("END POST /api/reference-data/reload published={} nodesNotified={} took={}ms",
                r.published(), r.nodesNotified(), System.currentTimeMillis() - start);
        return r;
    }
}
