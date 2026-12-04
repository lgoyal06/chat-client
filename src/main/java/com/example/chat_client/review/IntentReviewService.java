package com.example.chat_client.review;

import com.example.chat_client.dto.IntentExampleDto;
import com.example.chat_client.dto.IntentInfo;
import com.example.chat_client.redis.ReferenceDataStore;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.util.List;
import java.util.Set;

/**
 * Admin review of intent near-misses. Only questions still to review (status NEW) are listed, page by page;
 * a reviewed question becomes APPROVED (tagged and added as an intent example) or REJECTED and leaves the list.
 */
@Slf4j
@Service
public class IntentReviewService {

    private static final Set<String> STATUSES = Set.of("NEW", "APPROVED", "REJECTED");
    /** Page sizes offered on the review page. */
    public static final Set<Integer> PAGE_SIZES = Set.of(25, 50, 100);
    private static final int MAX_EXAMPLE_LENGTH = 500;

    /** intent_review with intent codes instead of ids (intent master table). */
    private static final String SELECT = """
            SELECT r.id, r.question_text, t.intent_code AS top_intent, r.top_score,
                   s.intent_code AS second_intent, r.second_score, r.status, a.intent_code AS approved_intent,
                   r.approved_example_id, r.reviewed_by, r.reviewed_at, r.created_at
            FROM intent_review r
              JOIN intent t ON t.id = r.top_intent_id
              LEFT JOIN intent s ON s.id = r.second_intent_id
              LEFT JOIN intent a ON a.id = r.approved_intent_id
            """;

    private static final RowMapper<IntentReviewItem> ROW = (rs, i) -> new IntentReviewItem(
            rs.getLong("id"), rs.getString("question_text"),
            rs.getString("top_intent"), rs.getDouble("top_score"),
            rs.getString("second_intent"), (Double) rs.getObject("second_score", Double.class),
            rs.getString("status"), rs.getString("approved_intent"),
            (Long) rs.getObject("approved_example_id", Long.class), rs.getString("reviewed_by"),
            toLocal(rs.getTimestamp("reviewed_at")), toLocal(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbc;
    private final ReferenceDataStore store;

    public IntentReviewService(JdbcTemplate jdbc, ReferenceDataStore store) {
        this.jdbc = jdbc;
        this.store = store;
    }

    /**
     * Read-only, paged: active intent examples (questions the assistant understands), newest first, as the nodes use
     * them (Redis copy, MySQL fallback). Examples are added only by approving questions in the review queue.
     */
    public ExamplePage examples(int page, int size) {
        checkPaging(page, size);
        List<IntentExampleDto> active = store.intentExamples().stream()
                .filter(IntentExampleDto::active)
                .sorted(java.util.Comparator.comparing(IntentExampleDto::id).reversed())
                .toList();
        int from = (int) Math.min((long) page * size, active.size());
        int to = Math.min(from + size, active.size());
        return new ExamplePage(active.subList(from, to), active.size(), page, size);
    }

    /** Intents an example can be tagged with: enabled rows of the intent master table, in display order. */
    public List<IntentInfo> taggableIntents() {
        return jdbc.query("SELECT intent_code, intent_name, description FROM intent WHERE is_enabled = TRUE ORDER BY display_order, id",
                (rs, i) -> new IntentInfo(rs.getString("intent_code"), rs.getString("intent_name"), rs.getString("description")));
    }

    /**
     * Questions still to review, highest score first (closest to being routed: the easiest wins), page by page.
     * @param page 0-based page number
     * @param size 25, 50 or 100
     */
    @Transactional(readOnly = true)
    public IntentReviewPage pending(int page, int size) {
        return page("NEW", "r.top_score DESC, r.id DESC", page, size);
    }

    /** Rejected questions, most recently reviewed first (kept so they can be approved later if needed). */
    @Transactional(readOnly = true)
    public IntentReviewPage rejected(int page, int size) {
        return page("REJECTED", "r.reviewed_at DESC, r.id DESC", page, size);
    }

    private static void checkPaging(int page, int size) {
        if (!PAGE_SIZES.contains(size))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page size must be one of " + PAGE_SIZES.stream().sorted().toList());
        if (page < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page must be 0 or more");
    }

    private IntentReviewPage page(String status, String order, int page, int size) {
        checkPaging(page, size);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM intent_review WHERE status = ?", Long.class, status);
        List<IntentReviewItem> items = jdbc.query(
                SELECT + "WHERE r.status = ? ORDER BY " + order + " LIMIT ? OFFSET ?",
                ROW, status, size, (long) page * size);
        return new IntentReviewPage(items, total == null ? 0 : total, page, size);
    }

    /** Counts per status, for the page header. */
    @Transactional(readOnly = true)
    public java.util.Map<String, Integer> counts() {
        java.util.Map<String, Integer> m = new java.util.LinkedHashMap<>();
        STATUSES.stream().sorted().forEach(s -> m.put(s, 0));
        jdbc.query("SELECT status, COUNT(*) n FROM intent_review GROUP BY status",
                rs -> { m.put(rs.getString("status"), rs.getInt("n")); });
        return m;
    }

    /**
     * Approves: adds the (edited) text as an example of {@code intent} and marks the row APPROVED, in one transaction.
     * The caller then triggers the reference-data reload so every node uses the new example.
     */
    @Transactional
    public IntentReviewItem addExample(long id, String intent, String exampleText, String reviewedBy) {
        String tag = validIntent(intent);
        String text = exampleText == null ? "" : exampleText.strip();
        if (text.length() < 3 || text.length() > MAX_EXAMPLE_LENGTH)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Example text must be 3 to " + MAX_EXAMPLE_LENGTH + " characters");

        // example_text is unique in the table (any intent): a clear message instead of a constraint error
        List<String> existing = jdbc.queryForList("""
                SELECT i.intent_name FROM intent_example e JOIN intent i ON i.id = e.intent_id
                WHERE LOWER(e.example_text) = LOWER(?)""", String.class, text);
        if (!existing.isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This example already exists (" + existing.get(0) + ")");

        claim(id);   // must still be NEW (fails if someone else already reviewed it)
        jdbc.update("""
                INSERT INTO intent_example (intent_id, example_text, created_by)
                VALUES ((SELECT id FROM intent WHERE intent_code = ?), ?, ?)""", tag, text, reviewer(reviewedBy));
        Long exampleId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);   // same connection (transaction)
        jdbc.update("""
                UPDATE intent_review SET status = 'APPROVED',
                       approved_intent_id = (SELECT id FROM intent WHERE intent_code = ?), approved_example_id = ?,
                       reviewed_by = ?, reviewed_at = CURRENT_TIMESTAMP(6)
                WHERE id = ?""", tag, exampleId, reviewer(reviewedBy), id);
        log.info("Intent review {}: approved, added as {} example id={} by {}", id, tag, exampleId, reviewer(reviewedBy));
        return get(id);
    }

    @Transactional
    public IntentReviewItem reject(long id, String reviewedBy) {
        int n = jdbc.update("""
                UPDATE intent_review SET status = 'REJECTED', reviewed_by = ?, reviewed_at = CURRENT_TIMESTAMP(6)
                WHERE id = ? AND status = 'NEW'""", reviewer(reviewedBy), id);
        if (n == 0) throw notNew(id);
        log.info("Intent review {}: rejected by {}", id, reviewer(reviewedBy));
        return get(id);
    }

    /** Locks the row and checks it is still NEW (two admins cannot add the same question twice). */
    private void claim(long id) {
        List<String> status = jdbc.queryForList("SELECT status FROM intent_review WHERE id = ? FOR UPDATE", String.class, id);
        if (status.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Review item " + id + " not found");
        if (!"NEW".equals(status.get(0))) throw notNew(id);
    }

    private IntentReviewItem get(long id) {
        return jdbc.queryForObject(SELECT + "WHERE r.id = ?", ROW, id);
    }

    private String validIntent(String intent) {
        List<String> codes = taggableIntents().stream().map(IntentInfo::code).toList();
        if (intent == null || !codes.contains(intent))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Intent must be one of " + codes);
        return intent;
    }

    private static ResponseStatusException notNew(long id) {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Review item " + id + " was already reviewed or does not exist");
    }

    /** Until the backend has real authentication the UI sends the user name; never trust it for security. */
    private static String reviewer(String name) {
        return name == null || name.isBlank() ? "unknown" : name.strip().substring(0, Math.min(100, name.strip().length()));
    }

    private static java.time.LocalDateTime toLocal(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }
}
