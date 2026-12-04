package com.example.chat_client.service;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

/**
 * Picks the answer text from a ChatResponse. With extended thinking a response can hold several generations
 * (thinking block(s), then the text); getResult() returns the first one, which may have no text.
 * Rule: the last generation with non-blank text, else the first one.
 */
public final class ChatResponses {

    private ChatResponses() { }

    public static AssistantMessage answer(ChatResponse response) {
        AssistantMessage first = null, withText = null;
        if (response != null && response.getResults() != null) {
            for (Generation g : response.getResults()) {
                if (g == null || g.getOutput() == null) continue;
                if (first == null) first = g.getOutput();
                String t = g.getOutput().getText();
                if (t != null && !t.isBlank()) withText = g.getOutput();
            }
        }
        return withText != null ? withText : first;
    }

    public static String text(ChatResponse response) {
        AssistantMessage m = answer(response);
        return m == null || m.getText() == null ? "" : m.getText();
    }
}
