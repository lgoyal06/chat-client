package com.example.chat_client.dto;

import java.time.LocalDateTime;

/** One approved intent example (table intent_example); intent is the intent code. createdBy = who approved it. */
public record IntentExampleDto(Long id, String intent, String exampleText, boolean active,
                               String createdBy, LocalDateTime createdAt) { }
