package com.example.chat_client.cascade;

import com.example.chat_client.dto.IntentExampleDto;
import com.example.chat_client.redis.ReferenceDataStore;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Classifies a question by meaning: embeds it and compares it (cosine similarity) with the embedded
 * example questions from intent_example. The best intent wins only if
 *   score >= threshold  AND  score - second-best intent's score >= margin;
 * otherwise OTHER (the LLM answers). Any failure (embedding API down, no examples) also gives OTHER,
 * so routing can only make the system faster, never break it.
 *
 * Examples are embedded once and re-embedded only when the table content changes (checked every refresh).
 * Threshold and margin must be tuned on a labelled set of real questions (see the logged scores).
 */
@Slf4j
@Component
public class IntentRouter {

    /**
     * intent = decision (OTHER if not confident); score = best score; top / second = nearest two intents with
     * the second's score (kept for OTHER too, so near-misses can be reviewed).
     */
    public record Route(Intent intent, double score, Intent top, Intent second, double secondScore) {
        public Route(Intent intent, double score) {
            this(intent, score, null, null, 0);
        }
    }

    private record Example(Intent intent, float[] vector) { }
    private record Index(String signature, List<Example> examples) { }

    private final EmbeddingModel embeddings;
    private final ReferenceDataStore store;
    private final double threshold;
    private final double margin;
    private final AtomicReference<Index> index = new AtomicReference<>(new Index("", List.of()));

    public IntentRouter(EmbeddingModel embeddings, ReferenceDataStore store,
                        @Value("${app.intent.threshold}") double threshold,
                        @Value("${app.intent.margin}") double margin) {
        this.embeddings = embeddings;
        this.store = store;
        this.threshold = threshold;
        this.margin = margin;
    }

    /** Loads and embeds the examples at startup and whenever the table changes. */
    @EventListener(ApplicationReadyEvent.class)
    public void refresh() {
        try {
            List<IntentExampleDto> rows = store.intentExamples().stream()      // Redis first, MySQL fallback
                    .filter(IntentExampleDto::active).toList();
            StringBuilder sig = new StringBuilder();
            rows.forEach(r -> sig.append(r.intent()).append('|').append(r.exampleText()).append('\n'));
            String signature = Hashing.sha256(sig.toString());
            if (signature.equals(index.get().signature())) return;            // unchanged: no embedding calls
            if (rows.isEmpty()) {
                index.set(new Index(signature, List.of()));
                log.warn("Intent routing disabled: no active rows in intent_example");
                return;
            }
            List<float[]> vectors = embeddings.embed(rows.stream().map(IntentExampleDto::exampleText).toList());
            List<Example> examples = new java.util.ArrayList<>(rows.size());
            for (int i = 0; i < rows.size(); i++)
                examples.add(new Example(Intent.valueOf(rows.get(i).intent()), vectors.get(i)));
            index.set(new Index(signature, List.copyOf(examples)));
            log.info("Intent examples embedded: {} examples", examples.size());
        } catch (RuntimeException e) {
            log.warn("Intent examples not embedded (routing falls back to the LLM until the next refresh): {}", e.toString());
        }
    }

    public Route route(String question) {
        List<Example> examples = index.get().examples();
        if (examples.isEmpty()) return new Route(Intent.OTHER, 0);
        try {
            float[] q = embeddings.embed(question);
            Map<Intent, Double> best = new EnumMap<>(Intent.class);           // best score per intent
            for (Example e : examples) best.merge(e.intent(), cosine(q, e.vector()), Math::max);

            Intent top = null, runnerUp = null;
            double first = -1, second = -1;
            for (Map.Entry<Intent, Double> en : best.entrySet()) {
                double v = en.getValue();
                if (v > first) { second = first; runnerUp = top; first = v; top = en.getKey(); }
                else if (v > second) { second = v; runnerUp = en.getKey(); }
            }
            boolean confident = first >= threshold && first - Math.max(second, 0) >= margin;
            log.info("Intent route: top={} score={} second={} -> {}",
                    top, round(first), round(second), confident ? top : Intent.OTHER);
            return new Route(confident ? top : Intent.OTHER, first, top, runnerUp, Math.max(second, 0));
        } catch (RuntimeException e) {
            log.warn("Intent routing failed, using the LLM: {}", e.toString());
            return new Route(Intent.OTHER, 0);
        }
    }

    public double threshold() {
        return threshold;
    }

    static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
