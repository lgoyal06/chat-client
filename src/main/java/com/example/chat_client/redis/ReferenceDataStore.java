package com.example.chat_client.redis;

import com.example.chat_client.admin.RefundRuleAdminService;
import com.example.chat_client.dto.IntentExampleDto;
import com.example.chat_client.dto.RefundRuleDto;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/**
 * Where nodes read reference data from: Redis first, MySQL only if the Redis copy is missing or Redis is down.
 *
 * <pre>
 * Keys (JSON array of all rows, active and inactive; no TTL: rewritten on every change):
 *   app.reference-data.redis-key-refund-rules     e.g. bmtt:refdata:refund-rules
 *   app.reference-data.redis-key-intent-examples  e.g. bmtt:refdata:intent-examples
 * Read:  Redis -> found: use it | missing: MySQL, then write the copy to Redis | Redis down: MySQL
 * Write: after an admin change (after commit), MySQL -> Redis, then ReferenceDataSync publishes the event
 * </pre>
 * MySQL stays the source of truth; Redis is the shared copy every node loads from.
 */
@Slf4j
@Component
public class ReferenceDataStore {

    private static final String RULES_SQL =
            "SELECT " + RefundRuleAdminService.COLUMNS + " FROM refund_rule ORDER BY display_order, id";
    private static final String EXAMPLES_SQL = """
            SELECT e.id, i.intent_code, e.example_text, e.is_active, e.created_by, e.created_at
            FROM intent_example e JOIN intent i ON i.id = e.intent_id ORDER BY e.id""";

    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final String rulesKey;
    private final String examplesKey;

    public ReferenceDataStore(StringRedisTemplate redis, JdbcTemplate jdbc, ObjectMapper json,
                              @Value("${app.reference-data.redis-key-refund-rules}") String rulesKey,
                              @Value("${app.reference-data.redis-key-intent-examples}") String examplesKey) {
        this.redis = redis;
        this.jdbc = jdbc;
        this.json = json;
        this.rulesKey = rulesKey;
        this.examplesKey = examplesKey;
    }

    public List<RefundRuleDto> refundRules() {
        return read("refund rules", rulesKey, RefundRuleDto[].class, this::rulesFromDb);
    }

    public List<IntentExampleDto> intentExamples() {
        return read("intent examples", examplesKey, IntentExampleDto[].class, this::examplesFromDb);
    }

    /** After an admin change: copies both tables from MySQL to Redis. Throws if Redis is down (caller handles). */
    public void copyDbToRedis() {
        redis.opsForValue().set(rulesKey, json.writeValueAsString(rulesFromDb()));
        redis.opsForValue().set(examplesKey, json.writeValueAsString(examplesFromDb()));
        log.info("Reference data written to Redis ({}, {})", rulesKey, examplesKey);
    }

    private <T> List<T> read(String what, String key, Class<T[]> type, Supplier<List<T>> db) {
        String cached;
        try {
            cached = redis.opsForValue().get(key);
        } catch (DataAccessException e) {
            log.warn("{}: Redis unavailable ({}); loading from MySQL", what, e.getMessage());
            return db.get();
        }
        if (cached != null) {
            try {
                List<T> rows = Arrays.asList(json.readValue(cached, type));
                log.debug("{}: loaded {} rows from Redis", what, rows.size());
                return rows;
            } catch (RuntimeException e) {
                log.warn("{}: Redis copy unreadable ({}); loading from MySQL", what, e.toString());
            }
        }
        List<T> rows = db.get();
        try {
            redis.opsForValue().set(key, json.writeValueAsString(rows));
            log.info("{}: not in Redis; loaded {} rows from MySQL and wrote the copy to Redis", what, rows.size());
        } catch (DataAccessException e) {
            log.warn("{}: loaded from MySQL; Redis copy not written ({})", what, e.getMessage());
        }
        return rows;
    }

    private List<RefundRuleDto> rulesFromDb() {
        return jdbc.query(RULES_SQL, RefundRuleAdminService.ROW);
    }

    private List<IntentExampleDto> examplesFromDb() {
        return jdbc.query(EXAMPLES_SQL, (rs, i) -> new IntentExampleDto(
                rs.getLong("id"), rs.getString("intent_code"), rs.getString("example_text"), rs.getBoolean("is_active"),
                rs.getString("created_by"),
                rs.getTimestamp("created_at") == null ? null : rs.getTimestamp("created_at").toLocalDateTime()));
    }
}
