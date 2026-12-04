package com.example.chat_client.review;

import com.example.chat_client.dto.IntentExampleDto;

import java.util.List;

/** One page of active intent examples (questions the assistant understands). page is 0-based. */
public record ExamplePage(List<IntentExampleDto> items, long total, int page, int size) { }
