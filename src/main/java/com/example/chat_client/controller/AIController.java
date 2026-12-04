package com.example.chat_client.controller;

import com.example.chat_client.cascade.ChatAnswer;
import com.example.chat_client.cascade.ChatOrchestrator;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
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


    private final ChatOrchestrator orchestrator;

    public AIController(ChatOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    /** Refund cascade: cache -> intent -> rules/templates -> LLM (see ChatOrchestrator). */
    @Operation(summary = "Ask the active LLM a question; returns plain text")
    @GetMapping(value = "/ask", produces = MediaType.TEXT_PLAIN_VALUE)
    public String ask(@RequestParam @NotBlank String userPrompt,
                      @Parameter(description = "Chat id from the UI, e.g. a UUID; same id for every message of one chat")
                      @RequestParam @Pattern(regexp = "[A-Za-z0-9-]{8,64}") String conversationId
                      ) {
        long start = System.currentTimeMillis();
        // Log size only, never the prompt text (may contain personal data).
        log.info("START GET /api/chat/ask promptLength={}", userPrompt.length());
        ChatAnswer answer = orchestrator.answer(conversationId, userPrompt);
        log.info("END GET /api/chat/ask servedBy={} replyLength={} took={}ms", answer.source(),
                answer.text() == null ? 0 : answer.text().length(), System.currentTimeMillis() - start);
        return answer.text();
    }
}
