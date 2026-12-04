package com.example.chat_client.memory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.ai.chat.messages.Message;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class ConversationHistory {

    private final Map<String, Deque<Message>> store = new ConcurrentHashMap<>();
    private final int window;

    ConversationHistory(@Value("${app.chat.memory-window}") int window) {
        this.window = window;
    }

    public List<Message> history(String conversationId) {
        Deque<Message> history = store.get(conversationId);
        if (history == null) {
            return List.of();
        }
        synchronized (history) {          // isEmpty() too: ArrayDeque is not thread-safe
            return history.isEmpty() ? List.of() : List.copyOf(history);
        }
    }


    public void add(String conversationId, Message... messages) {
        Deque<Message> d = store.computeIfAbsent(conversationId, id -> new ArrayDeque<Message>());
        synchronized (d) {
            for (Message message : messages) {
                d.addLast(message);
                while (d.size() > window) d.removeFirst();
            }
        }
    }

    public void clear(String conversationId) {
        store.remove(conversationId);
    }

}