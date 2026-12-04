package com.example.chat_client.redis;

import com.example.chat_client.cascade.IntentRouter;
import com.example.chat_client.correlation.CorrelationId;
import com.example.chat_client.refund.RefundRules;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.SubscriptionListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps refund rules and intent examples the same on every node, event-driven (no polling).
 *
 * <pre>
 * Change (admin screen or POST /api/reference-data/reload, after the DB commit):
 *   MySQL -> Redis keys (ReferenceDataStore.copyDbToRedis) -> PUBLISH app.reference-data.channel
 * Every node (including the publisher) on the message:
 *   RefundRules.refresh() + IntentRouter.refresh() -> read the Redis keys -> replace the in-memory copy
 * Redis down at change time:
 *   this node reloads (from MySQL); pendingPublish = true; when the node re-subscribes (Redis back) it writes
 *   Redis + publishes, so other nodes and Redis never stay on old data.
 * (Re)subscribe to the channel (startup, reconnect): reload from Redis, catching up on any missed message.
 * No polling: only events.
 * </pre>
 */
@Slf4j
@Component
public class ReferenceDataSync implements MessageListener, SubscriptionListener {

    /** What the change did, returned to the admin. */
    public record ReloadResult(boolean published, long nodesNotified, String rulesVersion) { }

    private final StringRedisTemplate redis;
    private final ReferenceDataStore store;
    private final RefundRules rules;
    private final IntentRouter intents;
    private final String channel;
    private final AtomicBoolean pendingPublish = new AtomicBoolean();

    public ReferenceDataSync(StringRedisTemplate redis, RedisMessageListenerContainer listenerContainer,
                             ReferenceDataStore store, RefundRules rules, IntentRouter intents,
                             @Value("${app.reference-data.channel}") String channel) {
        this.redis = redis;
        this.store = store;
        this.rules = rules;
        this.intents = intents;
        this.channel = channel;
        listenerContainer.addMessageListener(this, new ChannelTopic(channel));
    }

    /** Call after a committed change: MySQL -> Redis -> publish. Every node then reloads from Redis. */
    public ReloadResult reloadEverywhere() {
        try {
            long n = publish();
            pendingPublish.set(false);
            return new ReloadResult(true, n, rules.current().version());   // this node reloads via its own message
        } catch (DataAccessException e) {
            pendingPublish.set(true);
            log.warn("Redis unavailable ({}); this node reloads from MySQL, Redis + other nodes updated when Redis is back",
                    e.getMessage());
            reload("local reload (Redis down)");
            return new ReloadResult(false, 0, rules.current().version());
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String cid = CorrelationId.sanitize(new String(message.getBody(), StandardCharsets.UTF_8).trim());
        CorrelationId.runWith(cid != null ? cid : "refdata-" + shortId(), () -> reload("Redis message"));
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
            if (pendingPublish.get()) retryPublish();
            else reload("subscribed to channel");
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

    private void retryPublish() {
        try {
            publish();
            pendingPublish.set(false);
            log.info("Redis back: pending reference data change written to Redis and published");
        } catch (DataAccessException e) {
            log.warn("Redis still unavailable: {}", e.getMessage());
        }
    }

    private long publish() {
        store.copyDbToRedis();
        String cid = CorrelationId.current();
        Long receivers = redis.convertAndSend(channel, cid == null ? "" : cid);
        long n = receivers == null ? 0 : receivers;
        log.info("Reference data change published to {} node(s) on {}", n, channel);
        return n;
    }

    private void reload(String reason) {
        log.info("{}: reloading refund rules and intent examples", reason);
        rules.refresh();
        intents.refresh();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
