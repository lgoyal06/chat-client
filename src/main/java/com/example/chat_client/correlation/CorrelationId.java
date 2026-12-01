package com.example.chat_client.correlation;

import org.slf4j.MDC;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Correlation id helpers. The id travels:
 *   UI (X-Correlation-Id header) -> CorrelationIdFilter -> MDC (every log line)
 *   -> outgoing HTTP calls (CorrelationIdClientInterceptor) -> other services
 *   -> Redis pub/sub messages (active-LLM sync) -> other nodes' logs
 */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    private CorrelationId() { }

    public static String current() {
        return MDC.get(MDC_KEY);
    }

    public static String newId() {
        return UUID.randomUUID().toString();
    }

    /** Accept only safe ids from outside (prevents log injection); otherwise null. */
    public static String sanitize(String incoming) {
        return incoming != null && incoming.matches("[A-Za-z0-9._:-]{1,100}") ? incoming : null;
    }

    public static void set(String id) {
        MDC.put(MDC_KEY, id);
    }

    public static void clear() {
        MDC.remove(MDC_KEY);
    }

    /** Wrap a task so it runs with the caller's MDC (correlation id) on another thread. */
    public static <T> Supplier<T> propagate(Supplier<T> task) {
        Map<String, String> context = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            if (context != null) MDC.setContextMap(context); else MDC.clear();
            try {
                return task.get();
            } finally {
                if (previous != null) MDC.setContextMap(previous); else MDC.clear();
            }
        };
    }

    /** Run {@code task} with a given correlation id, restoring the previous one afterwards. */
    public static <T> T callWith(String id, Callable<T> task) throws Exception {
        String previous = current();
        set(id);
        try {
            return task.call();
        } finally {
            if (previous != null) set(previous); else clear();
        }
    }

    public static void runWith(String id, Runnable task) {
        String previous = current();
        set(id);
        try {
            task.run();
        } finally {
            if (previous != null) set(previous); else clear();
        }
    }
}
