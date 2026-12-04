package com.example.chat_client.usage;

/**
 * Tokens used by all LLM calls of the current /ask request.
 * The whole cascade runs on the request thread, so a ThreadLocal is enough: ChatOrchestrator opens it,
 * TokenUsageRecorder adds each call's provider numbers to it, ChatOrchestrator reads and clears it.
 * Outside a request (nothing opened) adding does nothing.
 */
public final class RequestUsage {

    /** Running totals; chatInput/chatOutput are the main LLM call only (purpose ANSWER). */
    public static final class Totals {
        public int calls, tokens, chatInput, chatOutput;
    }

    private static final ThreadLocal<Totals> CURRENT = new ThreadLocal<>();

    private RequestUsage() { }

    public static void open()  { CURRENT.set(new Totals()); }

    public static Totals close() {
        Totals t = CURRENT.get();
        CURRENT.remove();
        return t == null ? new Totals() : t;
    }

    static void add(String purpose, int input, int output, int total) {
        Totals t = CURRENT.get();
        if (t == null) return;
        t.calls++;
        t.tokens += total;
        if (TokenUsageRecorder.ANSWER.equals(purpose)) {
            t.chatInput += input;
            t.chatOutput += output;
        }
    }
}
