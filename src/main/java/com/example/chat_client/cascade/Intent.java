package com.example.chat_client.cascade;

/** What the customer is asking about. OTHER = no confident match; the LLM answers. */
public enum Intent {
    REFUND_AMOUNT, NO_SHOW, REFUND_TIMELINE, REFUND_METHOD, OUT_OF_SCOPE, OTHER
}
