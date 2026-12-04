package com.example.chat_client.cascade;

/**
 * The answer plus how it was produced (for logs; the API returns only the text).
 * detail = what exactly served it, e.g. "rule=FROM_360_MIN minutes=600", "model=ANTHROPIC:claude-...".
 */
public record ChatAnswer(String text, AnswerSource source, Intent intent, double score, String detail) {

    public ChatAnswer(String text, AnswerSource source, Intent intent, double score) {
        this(text, source, intent, score, "");
    }

    public ChatAnswer withDetail(String d) {
        return new ChatAnswer(text, source, intent, score, d);
    }
}
