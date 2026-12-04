package com.example.chat_client.refund;

import com.example.chat_client.cascade.Hashing;
import com.example.chat_client.dto.RefundRuleDto;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Approved answer templates (app.refund.answers.*), filled with values from the refund rules.
 * Placeholders: {when}, {percent}, {payout}. {payout} is filled only when the refund is above 0%.
 */
@Component
public class RefundAnswers {

    private final String amount;
    private final String noShow;
    private final String timeline;
    private final String method;
    private final String askTime;
    private final String outOfScope;

    public RefundAnswers(@Value("${app.refund.answers.amount}") String amount,
                         @Value("${app.refund.answers.no-show}") String noShow,
                         @Value("${app.refund.answers.timeline}") String timeline,
                         @Value("${app.refund.answers.method}") String method,
                         @Value("${app.refund.answers.ask-time}") String askTime,
                         @Value("${app.refund.answers.out-of-scope}") String outOfScope) {
        this.amount = amount;
        this.noShow = noShow;
        this.timeline = timeline;
        this.method = method;
        this.askTime = askTime;
        this.outOfScope = outOfScope;
    }

    public String amount(int minutesBeforeDeparture, RefundRuleDto rule, String payout) {
        return fill(amount.replace("{when}", describe(minutesBeforeDeparture)), rule.refundPercent(), payout);
    }

    public String noShow(RefundRuleDto rule, String payout) {
        return fill(noShow, rule.refundPercent(), payout);
    }

    /**
     * Fills {percent} and {payout}. The payout sentence ("Refunds reach ... in 5 to 7 working days") is added only
     * when money is actually paid back (percent > 0); for a 0% refund it would be misleading, so it is left out.
     */
    static String fill(String text, int percent, String payout) {
        return text.replace("{percent}", String.valueOf(percent))
                .replace("{payout}", percent > 0 ? payout : "")
                .strip();
    }

    public String timeline(String payout) { return timeline.replace("{payout}", payout); }

    public String method(String payout)   { return method.replace("{payout}", payout); }

    public String askTime()               { return askTime; }

    public String outOfScope()            { return outOfScope; }

    /** Changes whenever a template changes; part of the answer-cache version. */
    public String templatesVersion() {
        return Hashing.sha256(String.join("|", amount, noShow, timeline, method, askTime, outOfScope)).substring(0, 12);
    }

    /** 600 -> "10 hours", 2880 -> "2 days", 1800 -> "1 day and 6 hours", 30 -> "30 minutes". */
    static String describe(int minutes) {
        int days = minutes / 1440;
        int hours = (minutes % 1440) / 60;
        int mins = minutes % 60;
        StringBuilder sb = new StringBuilder();
        append(sb, days, "day");
        append(sb, hours, "hour");
        if (days == 0) append(sb, mins, "minute");          // minutes only matter below one day
        return sb.isEmpty() ? "0 minutes" : sb.toString();
    }

    private static void append(StringBuilder sb, int value, String unit) {
        if (value == 0) return;
        if (!sb.isEmpty()) sb.append(" and ");
        sb.append(value).append(' ').append(unit).append(value == 1 ? "" : "s");
    }
}
