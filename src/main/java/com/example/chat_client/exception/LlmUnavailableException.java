package com.example.chat_client.exception;

/**
 * The LLM could not produce a reply (circuit open, timeout, provider error, node busy).
 * Mapped to HTTP 503 with the user-facing message from app.llm.messages.unavailable.
 */
public class LlmUnavailableException extends RuntimeException {

    public enum Reason { CIRCUIT_OPEN, BUSY, TIMEOUT, PROVIDER_ERROR, REQUEST_REJECTED }

    private final Reason reason;

    public LlmUnavailableException(Reason reason, String internalDetail, Throwable cause) {
        super(reason + ": " + internalDetail, cause);
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
