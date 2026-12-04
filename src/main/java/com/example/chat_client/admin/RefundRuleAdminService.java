package com.example.chat_client.admin;

import com.example.chat_client.dto.RefundRuleDto;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Create / update / delete refund rules (table refund_rule).
 * Every change is checked against the WHOLE active rule set inside the transaction, so the policy can never be
 * left with a gap: there must be an active time band starting at 0 minutes, no two active bands may start at the
 * same minute, and at most one active no-show rule. An invalid change is rolled back with 400.
 * rule_code is generated here (FROM_360_MIN, NO_SHOW, ...) and never changes; ids come from AUTO_INCREMENT.
 * The caller publishes the reference-data reload after the commit.
 */
@Slf4j
@Service
public class RefundRuleAdminService {

    private static final int MAX_MINUTES = 525_600;     // one year

    public static final String COLUMNS = """
            id, rule_code, rule_name, min_minutes_before, refund_percent, is_no_show, display_order, is_active,
            created_by, updated_by, created_at, updated_at""";

    public static final RowMapper<RefundRuleDto> ROW = (rs, i) -> new RefundRuleDto(
            rs.getLong("id"), rs.getString("rule_code"), rs.getString("rule_name"),
            (Integer) rs.getObject("min_minutes_before", Integer.class), rs.getInt("refund_percent"),
            rs.getBoolean("is_no_show"), rs.getInt("display_order"), rs.getBoolean("is_active"),
            rs.getString("created_by"), rs.getString("updated_by"),
            local(rs.getTimestamp("created_at")), local(rs.getTimestamp("updated_at")));

    private final JdbcTemplate jdbc;

    public RefundRuleAdminService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<RefundRuleDto> list() {
        return jdbc.query("SELECT " + COLUMNS + " FROM refund_rule ORDER BY display_order, id", ROW);
    }

    @Transactional
    public RefundRuleDto create(RefundRuleDto r) {
        RefundRuleDto v = validate(r);
        String code = newCode(v);
        String user = user(r.updatedBy());
        jdbc.update("""
                INSERT INTO refund_rule (rule_code, rule_name, min_minutes_before, refund_percent, is_no_show,
                                         display_order, is_active, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                code, v.ruleName(), v.minMinutesBefore(), v.refundPercent(), v.noShow(), v.displayOrder(), v.active(),
                user, user);
        checkRuleSet();
        RefundRuleDto saved = jdbc.queryForObject("SELECT " + COLUMNS + " FROM refund_rule WHERE rule_code = ?", ROW, code);
        log.info("Refund rule created by {}: {}", user, saved);
        return saved;
    }

    @Transactional
    public RefundRuleDto update(long id, RefundRuleDto r) {
        RefundRuleDto v = validate(r);
        String user = user(r.updatedBy());
        int n = jdbc.update("""
                UPDATE refund_rule SET rule_name = ?, min_minutes_before = ?, refund_percent = ?, is_no_show = ?,
                       display_order = ?, is_active = ?, updated_by = ?
                WHERE id = ?""",
                v.ruleName(), v.minMinutesBefore(), v.refundPercent(), v.noShow(), v.displayOrder(), v.active(), user, id);
        if (n == 0) throw bad(HttpStatus.NOT_FOUND, "Refund rule " + id + " not found");
        checkRuleSet();
        RefundRuleDto saved = jdbc.queryForObject("SELECT " + COLUMNS + " FROM refund_rule WHERE id = ?", ROW, id);
        log.info("Refund rule updated by {}: {}", user, saved);
        return saved;
    }

    @Transactional
    public void delete(long id, String deletedBy) {
        int n = jdbc.update("DELETE FROM refund_rule WHERE id = ?", id);
        if (n == 0) throw bad(HttpStatus.NOT_FOUND, "Refund rule " + id + " not found");
        checkRuleSet();
        log.info("Refund rule deleted by {}: id={}", user(deletedBy), id);
    }

    /** Readable, unique technical code: NO_SHOW, FROM_360_MIN, ... with _2, _3 if taken (e.g. by an inactive rule). */
    private String newCode(RefundRuleDto v) {
        String base = v.noShow() ? "NO_SHOW" : "FROM_" + v.minMinutesBefore() + "_MIN";
        String code = base;
        for (int n = 2; exists(code); n++) code = base + "_" + n;
        return code;
    }

    private boolean exists(String code) {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM refund_rule WHERE rule_code = ?", Integer.class, code);
        return c != null && c > 0;
    }

    /** Field checks; also normalises (name trimmed, minutes null for a no-show rule). */
    private RefundRuleDto validate(RefundRuleDto r) {
        if (r == null) throw bad(HttpStatus.BAD_REQUEST, "Rule is required");
        String name = r.ruleName() == null ? "" : r.ruleName().strip();
        if (name.length() < 3 || name.length() > 120) throw bad(HttpStatus.BAD_REQUEST, "Rule name: 3 to 120 characters");
        if (r.refundPercent() < 0 || r.refundPercent() > 100) throw bad(HttpStatus.BAD_REQUEST, "Refund percent: 0 to 100");
        Integer minutes = r.noShow() ? null : r.minMinutesBefore();
        if (!r.noShow() && (minutes == null || minutes < 0 || minutes > MAX_MINUTES))
            throw bad(HttpStatus.BAD_REQUEST, "Time before departure: 0 to " + MAX_MINUTES + " minutes for a time band");
        return new RefundRuleDto(r.id(), null, name, minutes, r.refundPercent(), r.noShow(), r.displayOrder(), r.active(),
                null, r.updatedBy(), null, null);
    }

    /** Checks the active rule set as it is after the change (same transaction); throws 400 to roll back. */
    private void checkRuleSet() {
        List<RefundRuleDto> active = jdbc.query("SELECT " + COLUMNS + " FROM refund_rule WHERE is_active = TRUE", ROW);
        Set<Integer> starts = new HashSet<>();
        boolean fromZero = false;
        int noShows = 0;
        for (RefundRuleDto r : active) {
            if (r.noShow()) { noShows++; continue; }
            if (!starts.add(r.minMinutesBefore()))
                throw bad(HttpStatus.BAD_REQUEST, "Two active time bands start at " + r.minMinutesBefore() + " minutes");
            if (r.minMinutesBefore() == 0) fromZero = true;
        }
        if (!fromZero)
            throw bad(HttpStatus.BAD_REQUEST, "An active time band must start at 0 minutes, otherwise some cancellations match no rule");
        if (noShows > 1) throw bad(HttpStatus.BAD_REQUEST, "Only one active no-show rule is allowed");
    }

    /** Until the backend has real authentication the UI sends the user name; never trust it for security. */
    private static String user(String name) {
        if (name == null || name.isBlank()) return "unknown";
        String n = name.strip();
        return n.length() > 100 ? n.substring(0, 100) : n;
    }

    private static LocalDateTime local(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }

    private static ResponseStatusException bad(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
