package com.example.chat_client.refund;

import java.time.LocalDateTime;

/**
 * Result of the small-LLM extraction, after validation.
 *
 * @param minutesBefore minutes between cancellation (now) and departure; null if unknown
 * @param noShow        the customer did not board
 * @param relative      true if the customer stated the gap directly ("10 hours before"); such an answer
 *                      does not depend on today's date and may be cached
 */
public record TimeExtraction(Integer minutesBefore, boolean noShow, boolean relative) {

    public static final TimeExtraction UNKNOWN = new TimeExtraction(null, false, false);

    public boolean usable() {
        return noShow || minutesBefore != null;
    }

    static TimeExtraction fromDeparture(LocalDateTime departure, LocalDateTime now) {
        long minutes = java.time.Duration.between(now, departure).toMinutes();
        return minutes < 0 ? UNKNOWN : new TimeExtraction((int) minutes, false, false);   // past departure: ask
    }
}
