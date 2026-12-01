package com.example.chat_client.event;

/**
 * Published (in-process) when the active LLM configuration changes in the DB.
 * Handled AFTER_COMMIT by ActiveLlmRedisSync: this node reloads from the DB, updates the Redis cache
 * and notifies the other nodes.
 */
public record ActiveLlmChangedEvent(Long configId) { }
