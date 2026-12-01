package com.example.chat_client.resilience;

import lombok.extern.slf4j.Slf4j;
import com.example.chat_client.config.LlmResilienceProperties;
import com.example.chat_client.correlation.CorrelationId;
import com.example.chat_client.enums.LLMProviders;
import com.example.chat_client.exception.LlmUnavailableException;
import com.example.chat_client.exception.LlmUnavailableException.Reason;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Per-node, per-provider resilience around every LLM call:
 *
 *   CircuitBreaker  ->  Bulkhead  ->  Retry  ->  TimeLimiter  ->  LLM call
 *   (outermost)                                              (innermost)
 *
 * - Breaker outside retry: one user request = one success/failure for the breaker, and an open breaker
 *   skips retries entirely (fail fast).
 * - Bulkhead caps concurrent calls to one provider on this node, so a slow provider can't take every thread.
 * - Retry only for retryable errors (timeouts, I/O, 408/409/429/5xx), exponential backoff with jitter.
 * - TimeLimiter bounds each attempt; calls run on virtual threads.
 * Each provider (ANTHROPIC, OPENAI) has its own breaker/bulkhead/retry, so one outage doesn't block the other.
 */
@Slf4j
@Component
public class LlmResilience {


    private final CircuitBreakerRegistry breakers;
    private final BulkheadRegistry bulkheads;
    private final RetryRegistry retries;
    private final TimeLimiter timeLimiter;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public LlmResilience(LlmResilienceProperties p) {
        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(p.cbSlidingWindowSize())
                .minimumNumberOfCalls(p.cbMinimumCalls())
                .failureRateThreshold(p.cbFailureRateThreshold())
                .slowCallDurationThreshold(p.cbSlowCallThreshold())
                .slowCallRateThreshold(p.cbSlowCallRateThreshold())
                .waitDurationInOpenState(p.cbOpenStateWait())
                .permittedNumberOfCallsInHalfOpenState(p.cbHalfOpenCalls())
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                // Only provider-side failures count; 400/401 etc. are our problem, not an outage.
                .recordException(LlmErrorClassifier::isRetryable)
                .build();

        RetryConfig retryConfig = RetryConfig.custom()
                .maxAttempts(p.maxAttempts())
                .intervalFunction(IntervalFunction.ofExponentialRandomBackoff(
                        p.initialBackoff(), p.backoffMultiplier(), p.backoffJitter()))
                .retryOnException(LlmErrorClassifier::isRetryable)
                .build();

        BulkheadConfig bulkheadConfig = BulkheadConfig.custom()
                .maxConcurrentCalls(p.bulkheadMaxConcurrentCalls())
                .maxWaitDuration(p.bulkheadMaxWait())
                .build();

        this.breakers = CircuitBreakerRegistry.of(cbConfig);
        this.retries = RetryRegistry.of(retryConfig);
        this.bulkheads = BulkheadRegistry.of(bulkheadConfig);
        this.timeLimiter = TimeLimiter.of(TimeLimiterConfig.custom()
                .timeoutDuration(p.timeout())
                .cancelRunningFuture(true)
                .build());

        // Log breaker state changes and retries (one listener per provider instance, attached on creation).
        breakers.getEventPublisher().onEntryAdded(e -> e.getAddedEntry().getEventPublisher()
                .onStateTransition(t -> log.warn("Circuit breaker [{}] {}", t.getCircuitBreakerName(),
                        t.getStateTransition())));
        retries.getEventPublisher().onEntryAdded(e -> e.getAddedEntry().getEventPublisher()
                .onRetry(r -> log.warn("Retry [{}] attempt {} after {} ms: {}", r.getName(),
                        r.getNumberOfRetryAttempts(), r.getWaitInterval().toMillis(),
                        r.getLastThrowable() == null ? "" : r.getLastThrowable().toString())));
    }

    /** Runs {@code llmCall} for {@code provider} with breaker, bulkhead, retry and timeout. */
    public String call(LLMProviders provider, Supplier<String> llmCall) {
        String name = provider.name();
        CircuitBreaker breaker = breakers.circuitBreaker(name);
        Bulkhead bulkhead = bulkheads.bulkhead(name);
        Retry retry = retries.retry(name);

        Callable<String> timed = TimeLimiter.decorateFutureSupplier(timeLimiter,
                () -> CompletableFuture.supplyAsync(CorrelationId.propagate(llmCall), executor));  // keep correlation id in logs
        Callable<String> decorated = CircuitBreaker.decorateCallable(breaker,
                Bulkhead.decorateCallable(bulkhead,
                        Retry.decorateCallable(retry, timed)));
        try {
            return decorated.call();
        } catch (CallNotPermittedException e) {
            throw new LlmUnavailableException(Reason.CIRCUIT_OPEN, name + " circuit is open", e);
        } catch (BulkheadFullException e) {
            throw new LlmUnavailableException(Reason.BUSY, name + " has too many concurrent calls", e);
        } catch (Exception e) {
            Reason reason = LlmErrorClassifier.isTimeout(e) ? Reason.TIMEOUT
                    : LlmErrorClassifier.isRetryable(e) ? Reason.PROVIDER_ERROR
                    : Reason.REQUEST_REJECTED;
            log.error("LLM call to {} failed ({}): {}", name, reason, e.toString());
            throw new LlmUnavailableException(reason, e.toString(), e);
        }
    }

    /** Current breaker state per provider, e.g. for a health/admin endpoint. */
    public CircuitBreaker.State state(LLMProviders provider) {
        return breakers.circuitBreaker(provider.name()).getState();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
