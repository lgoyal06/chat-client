package com.example.chat_client.cascade;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Two-level exact-match answer cache.
 *
 *   L1 - Caffeine, in this node's memory: bounded (max entries, least-recently/frequently used evicted first),
 *        expires after app.answer-cache.local.ttl (12h). No network call: sub-millisecond.
 *   L2 - Redis, shared by all nodes: expires after app.answer-cache.redis.ttl (24h) plus a random jitter
 *        (0..ttl-jitter), so entries written together (e.g. after a policy change) do not all expire at the
 *        same moment and send a burst of requests to the LLM (thundering herd).
 *
 * Read: L1 -> L2 (an L2 hit is copied into L1) -> miss. Write: both levels.
 * Key = prefix : policy version : sha256(normalised question). The version changes when the refund rules,
 * a template, a prompt or the active model changes, so stale answers are never looked up again; they simply
 * expire. Redis errors are ignored: a cache problem costs latency, never an answer.
 */
@Slf4j
@Component
public class AnswerCache {

    private final StringRedisTemplate redis;
    private final String prefix;
    private final Duration redisTtl;
    private final long redisJitterSeconds;
    private final Cache<String, String> local;

    public AnswerCache(StringRedisTemplate redis,
                       @Value("${app.answer-cache.key-prefix}") String prefix,
                       @Value("${app.answer-cache.local.max-size}") long localMaxSize,
                       @Value("${app.answer-cache.local.ttl}") Duration localTtl,
                       @Value("${app.answer-cache.redis.ttl}") Duration redisTtl,
                       @Value("${app.answer-cache.redis.ttl-jitter-max}") Duration redisJitter) {
        this.redis = redis;
        this.prefix = prefix;
        this.redisTtl = redisTtl;
        this.redisJitterSeconds = redisJitter.toSeconds();
        this.local = Caffeine.newBuilder()
                .maximumSize(localMaxSize)
                .expireAfterWrite(localTtl)
                .build();
    }

    /** A cached answer and the level it came from (CACHE_L1 or CACHE_L2). */
    public record Hit(String text, AnswerSource level) { }

    public Optional<Hit> get(String version, String question) {
        String key = key(version, question);
        String hit = local.getIfPresent(key);
        if (hit != null) {
            log.info("Answer cache: L1 hit (this node's memory)");
            return Optional.of(new Hit(hit, AnswerSource.CACHE_L1));
        }
        try {
            hit = redis.opsForValue().get(key);
        } catch (RuntimeException e) {
            log.warn("Answer cache L2 read failed (continuing without it): {}", e.toString());
            return Optional.empty();
        }
        if (hit == null) {
            log.info("Answer cache: miss (L1 and L2)");
            return Optional.empty();
        }
        local.put(key, hit);                          // next time this node answers from memory
        log.info("Answer cache: L2 hit (Redis), copied to L1");
        return Optional.of(new Hit(hit, AnswerSource.CACHE_L2));
    }

    public void put(String version, String question, String answer) {
        String key = key(version, question);
        local.put(key, answer);
        try {
            Duration ttl = redisTtlWithJitter();
            redis.opsForValue().set(key, answer, ttl);
            log.info("Answer cache: stored in L1 and L2 (Redis ttl={})", ttl);
        } catch (RuntimeException e) {
            log.warn("Answer cache L2 write failed (L1 still has it): {}", e.toString());
        }
    }

    /** Random per entry: 24h + a random value between 0 and ttl-jitter-max (e.g. 24h 0m 0s .. 26h 0m 0s). */
    private Duration redisTtlWithJitter() {
        long jitter = redisJitterSeconds <= 0 ? 0 : ThreadLocalRandom.current().nextLong(redisJitterSeconds + 1);
        return redisTtl.plusSeconds(jitter);
    }

    private String key(String version, String question) {
        return prefix + ":" + version + ":" + Hashing.sha256(normalise(question));
    }

    static String normalise(String q) {
        return q.toLowerCase(Locale.ROOT).strip()
                .replaceAll("\\s+", " ")
                .replaceAll("^[\\p{Punct}\\s]+|[\\p{Punct}\\s]+$", "");
    }
}
