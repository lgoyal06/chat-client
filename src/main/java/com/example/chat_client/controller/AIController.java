package com.example.chat_client.controller;

import com.example.chat_client.service.LlmRouter;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@Tag(name = "Chat", description = "Send prompts to the active LLM")
@RestController
@RequestMapping("/api/chat")
public class AIController {


    private final LlmRouter router;

    public AIController(LlmRouter router) {
        this.router = router;
    }

    /** Uses whichever LLM configuration is active (cached in memory, synced via Redis). */
    @Operation(summary = "Ask the active LLM a question; returns plain text")
    @GetMapping(value = "/ask", produces = MediaType.TEXT_PLAIN_VALUE)
    public String ask(@RequestParam String userPrompt) {
        long start = System.currentTimeMillis();
        // Log size only, never the prompt text (may contain personal data).
        log.info("START GET /api/chat/ask promptLength={}", userPrompt.length());
        String reply = router.ask(userPrompt);
        log.info("END GET /api/chat/ask replyLength={} took={}ms", reply == null ? 0 : reply.length(),
                System.currentTimeMillis() - start);
        return reply;
    }
}
