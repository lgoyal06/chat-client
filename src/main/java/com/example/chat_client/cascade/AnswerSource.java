package com.example.chat_client.cascade;

/** Which step of the cascade produced the answer (logged on every request as "SERVED BY"). */
public enum AnswerSource {
    /** Same question answered before: found in this node's memory (Caffeine). */
    CACHE_L1,
    /** Same question answered before: found in Redis (shared by all nodes). */
    CACHE_L2,
    /** Fixed approved text (timeline, method, out of scope). */
    TEMPLATE,
    /** Refund rule applied (time read by the small extraction model, or a no-show). */
    RULE,
    /** The time was unclear: we asked the customer for it. */
    CLARIFY,
    /** The main LLM answered. */
    LLM
}
