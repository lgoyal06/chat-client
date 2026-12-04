package com.example.chat_client.redis;

import com.example.chat_client.correlation.CorrelationId;
import com.example.chat_client.dto.ActiveLlmSnapshot;
import com.example.chat_client.event.ActiveLlmChangedEvent;
import com.example.chat_client.service.LlmConfigService;
import com.example.chat_client.service.LlmRouter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.SubscriptionListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps the active LLM the same on every node.
 * DB = source of truth. Redis = copy of the active config (one hash) + pub/sub "changed" event.
 * Node memory = what each chat request uses.
 *
 * <pre>
 * Read (startup, message, (re)subscribe to the channel): Redis first -> memory.
 *        Not in Redis   -> DB -> memory, and write it to Redis.
 *        Redis down     -> startup/message: DB -> memory.
 * Change (admin node, after commit): DB -> memory -> Redis copy -> PUBLISH "changed".
 *        Redis down     -> this node switches; the Redis write + publish happens when the node
 *                          re-subscribes (Redis back), so Redis never keeps an old config.
 * No polling: only events (admin change, pub/sub message, (re)subscription).
 * </pre>
 */
@Slf4j
@Component
public class ActiveLlmRedisSync implements MessageListener, SubscriptionListener {

    private final StringRedisTemplate redis;
    private final LlmRouter router;
    private final LlmConfigService configs;
    private final String key;
    private final String channel;
    /** A change on this node could not be written to Redis yet. */
    private final AtomicBoolean pendingPublish = new AtomicBoolean();

    public ActiveLlmRedisSync(StringRedisTemplate redis,
                              RedisMessageListenerContainer listenerContainer,
                              LlmRouter router,
                              LlmConfigService configs,
                              @Value("${app.llm.sync.redis-key}") String key,
                              @Value("${app.llm.sync.channel}") String channel) {
        this.redis = redis;
        this.router = router;
        this.configs = configs;
        this.key = key;
        this.channel = channel;
        listenerContainer.addMessageListener(this, new ChannelTopic(channel));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        CorrelationId.runWith("startup-" + shortId(), () -> refresh("startup", true));
    }

    /** Runs only after the DB transaction committed; errors are logged (the HTTP caller already got its answer). */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onLocalChange(ActiveLlmChangedEvent event) {
        log.info("Active LLM changed in DB (configId={})", event.configId());
        publishChange("local change");
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String cid = CorrelationId.sanitize(new String(message.getBody(), StandardCharsets.UTF_8).trim());
        // Log under the same correlation id as the admin request on the publishing node.
        CorrelationId.runWith(cid != null ? cid : "redis-" + shortId(), () -> refresh("Redis message", true));
    }

    /**
     * Subscription event (instead of polling). Fires when this node's subscription to the channel is confirmed:
     * at startup and after every reconnect to Redis. A node can only miss a pub/sub message while it is not
     * subscribed, so re-reading Redis here catches up on anything it missed; and if a change on this node could not
     * reach Redis (Redis was down), it is written and published now that Redis is back.
     */
    @Override
    public void onChannelSubscribed(byte[] channel, long count) {
        CorrelationId.runWith("subscribed-" + shortId(), () -> {
            if (pendingPublish.get()) publishChange("Redis back: publishing earlier change");
            else refresh("subscribed to channel", false);
        });
    }

    @Override
    public void onChannelUnsubscribed(byte[] channel, long count) {
        log.warn("Unsubscribed from {} (Redis connection lost?); will catch up when subscribed again",
                new String(channel, StandardCharsets.UTF_8));
    }

    @Override
    public void onPatternSubscribed(byte[] pattern, long count) { }

    @Override
    public void onPatternUnsubscribed(byte[] pattern, long count) { }

    /** Redis first; not found -> DB (and write it to Redis). Redis down -> DB only if {@code dbIfRedisDown}. */
    private void refresh(String reason, boolean dbIfRedisDown) {
        Optional<ActiveLlmSnapshot> cached;
        try {
            cached = ActiveLlmSnapshot.fromRedisHash(redis.opsForHash().entries(key));
        } catch (DataAccessException e) {
            if (dbIfRedisDown) {
                log.warn("{}: Redis unavailable ({}); loading from DB", reason, e.getMessage());
                loadFromDb(reason).ifPresent(router::apply);
            } else {
                log.debug("{}: Redis unavailable ({}); keeping current active LLM", reason, e.getMessage());
            }
            return;
        }
        if (cached.isPresent()) {
            if (router.apply(cached.get())) log.info("{}: loaded {} from Redis", reason, cached.get().describe());
            return;
        }
        log.info("{}: active LLM not found in Redis; loading from DB", reason);
        loadFromDb(reason).ifPresent(db -> {
            router.apply(db);
            try {
                writeRedis(db);
            } catch (DataAccessException e) {
                log.warn("{}: could not write active LLM to Redis ({})", reason, e.getMessage());
            }
        });
    }

    /** Admin node: DB -> memory -> Redis copy -> notify the other nodes. */
    private void publishChange(String reason) {
        Optional<ActiveLlmSnapshot> db = loadFromDb(reason);
        if (db.isEmpty()) return;
        router.apply(db.get());                                   // this node switches even if Redis is down
        try {
            writeRedis(db.get());
            String cid = CorrelationId.current();
            redis.convertAndSend(channel, cid != null ? cid : shortId());
            pendingPublish.set(false);
            log.info("{}: Redis updated with {} and other nodes notified", reason, db.get().describe());
        } catch (DataAccessException e) {
            pendingPublish.set(true);
            log.warn("{}: Redis unavailable ({}); will retry until Redis is back", reason, e.getMessage());
        }
    }

    private Optional<ActiveLlmSnapshot> loadFromDb(String reason) {
        try {
            Optional<ActiveLlmSnapshot> db = configs.loadActiveSnapshot();
            if (db.isEmpty()) log.warn("{}: no active LLM configuration in DB", reason);
            return db;
        } catch (RuntimeException e) {
            log.error("{}: cannot read active LLM from DB; keeping current one", reason, e);
            return Optional.empty();
        }
    }

    private void writeRedis(ActiveLlmSnapshot s) {
        redis.opsForHash().putAll(key, s.toRedisHash());
    }

    private static String shortId() {
        return CorrelationId.newId().substring(0, 8);
    }
}
