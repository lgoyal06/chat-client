package com.example.chat_client.resilience;

import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.concurrent.TimeoutException;

/**
 * Decides whether an LLM failure is worth retrying / counting against the circuit breaker.
 *
 * Retryable (provider-side, may succeed next time): timeouts, network I/O errors, HTTP 408, 409, 429, 5xx
 * (incl. Anthropic 529 "overloaded").
 * Not retryable (our side, will fail again): 400, 401, 403, 404, 422 ... These are returned immediately and
 * do NOT open the circuit breaker, because the provider itself is healthy.
 *
 * Works across Spring AI's provider SDKs by walking the cause chain and reading a status code from
 * Spring's RestClientResponseException or from any SDK exception exposing statusCode()
 * (e.g. Anthropic/OpenAI Java SDK service exceptions).
 */
public final class LlmErrorClassifier {

    private LlmErrorClassifier() { }

    public static boolean isRetryable(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof TimeoutException || t instanceof IOException) return true;
            String name = t.getClass().getSimpleName();
            if (name.equals("TransientAiException") || name.endsWith("IoException")) return true;
            if (name.equals("NonTransientAiException")) return false;
            Integer status = statusOf(t);
            if (status != null) return status == 408 || status == 409 || status == 429 || status >= 500;
            if (t.getCause() == t) break;
        }
        return false;
    }

    public static boolean isTimeout(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof TimeoutException) return true;
            if (t.getCause() == t) break;
        }
        return false;
    }

    /** HTTP status from Spring or SDK exceptions, or null if none. */
    static Integer statusOf(Throwable t) {
        if (t instanceof RestClientResponseException r) return r.getStatusCode().value();
        try {
            Method m = t.getClass().getMethod("statusCode");
            Object v = m.invoke(t);
            if (v instanceof Integer i) return i;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // not an exception type that exposes a status code
        }
        return null;
    }
}
