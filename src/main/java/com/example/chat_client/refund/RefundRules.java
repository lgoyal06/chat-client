package com.example.chat_client.refund;

import com.example.chat_client.cascade.Hashing;
import com.example.chat_client.dto.RefundRuleDto;
import com.example.chat_client.redis.ReferenceDataStore;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The refund policy held in memory on each node, loaded from Redis (MySQL only if the Redis copy is missing; see
 * ReferenceDataStore). Reloaded on every node when an admin changes the rules (Redis pub/sub, see ReferenceDataSync);
 * a node that was disconnected reloads when it re-subscribes. No polling.
 *
 * Also produces the policy version (hash of rules + payout text), used in answer-cache keys, and the policy
 * text inserted into the LLM system prompt, so the rule engine and the LLM always use the same policy.
 */
@Slf4j
@Component
public class RefundRules {

    /** Immutable view of the current rules. */
    public record Snapshot(List<RefundRuleDto> timeRules, RefundRuleDto noShowRule, String payoutText,
                           String version, String policyText) {

        /** Highest band whose minimum is reached; empty if no band matches. */
        public Optional<RefundRuleDto> forMinutes(int minutesBeforeDeparture) {
            return timeRules.stream()
                    .filter(r -> minutesBeforeDeparture >= r.minMinutesBefore())
                    .findFirst();
        }

        public Optional<RefundRuleDto> noShow() {
            return Optional.ofNullable(noShowRule);
        }
    }

    private final ReferenceDataStore store;
    private final String payoutText;
    private final AtomicReference<Snapshot> current = new AtomicReference<>();

    public RefundRules(ReferenceDataStore store, @Value("${app.refund.payout-text}") String payoutText) {
        this.store = store;
        this.payoutText = payoutText;
    }

    @PostConstruct
    void init() {
        refresh();
        if (current.get() == null) throw new IllegalStateException("Refund rules could not be loaded from refund_rule");
    }

    /** Called at startup and by ReferenceDataSync on every change event / (re)subscription. */
    public void refresh() {
        try {
            List<RefundRuleDto> all = store.refundRules().stream()          // Redis first, MySQL fallback
                    .filter(RefundRuleDto::active)
                    .sorted(Comparator.comparingInt(RefundRuleDto::displayOrder).thenComparing(RefundRuleDto::id))
                    .toList();
            List<RefundRuleDto> timeRules = all.stream()
                    .filter(r -> !r.noShow() && r.minMinutesBefore() != null)
                    .sorted(Comparator.comparingInt(RefundRuleDto::minMinutesBefore).reversed())
                    .toList();
            RefundRuleDto noShow = all.stream().filter(RefundRuleDto::noShow).findFirst().orElse(null);

            StringBuilder fingerprint = new StringBuilder(payoutText);
            StringBuilder policy = new StringBuilder();
            for (RefundRuleDto r : all) {
                fingerprint.append('|').append(r.ruleCode()).append(',').append(r.minMinutesBefore())
                        .append(',').append(r.refundPercent()).append(',').append(r.noShow()).append(',').append(r.ruleName());
                policy.append("- ").append(r.ruleName()).append(": ").append(r.refundPercent()).append("% refund.\n");
            }
            policy.append("- ").append(payoutText);

            Snapshot next = new Snapshot(timeRules, noShow, payoutText,
                    Hashing.sha256(fingerprint.toString()).substring(0, 12), policy.toString());
            Snapshot previous = current.getAndSet(next);
            if (previous == null || !previous.version().equals(next.version()))
                log.info("Refund rules loaded: version={} timeRules={} noShowRule={}",
                        next.version(), timeRules.size(), noShow != null);
        } catch (RuntimeException e) {
            log.warn("Refund rules refresh failed; keeping the current rules: {}", e.toString());
        }
    }

    public Snapshot current() {
        return current.get();
    }
}
