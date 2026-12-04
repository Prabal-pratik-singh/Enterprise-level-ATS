package com.ats.feedback;

import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** feedback_reports: one per account and resume version (V18). */
@Component
public class FeedbackReports {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public FeedbackReports(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public boolean exists(UUID userId, int version) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from feedback_reports where candidate_id = ? and resume_version = ?)",
                Boolean.class, userId, version));
    }

    /** The latest report of an earlier resume version — what the delta compares with. */
    public Optional<JsonNode> previous(UUID userId, int version) {
        return jdbc.query("""
                        select report::text from feedback_reports where candidate_id = ? and resume_version < ?
                         order by resume_version desc limit 1""",
                (rs, row) -> read(rs.getString(1)), userId, version).stream().findFirst();
    }

    /** Reports today whose suggestions the LLM wrote — the FEEDBACK_DAILY_CAP counter. */
    public int llmSuggestionsToday(UUID userId) {
        Integer count = jdbc.queryForObject("""
                select count(*) from feedback_reports where candidate_id = ? and created_at >= date_trunc('day', now())
                   and report->'suggestions'->>'source' = 'llm'""", Integer.class, userId);
        return count == null ? 0 : count;
    }

    /** A redelivered event finds the report already there and changes nothing. */
    public boolean save(UUID userId, int version, String reportJson) {
        return jdbc.update("""
                insert into feedback_reports (candidate_id, resume_version, report) values (?, ?, ?::jsonb)
                on conflict (candidate_id, resume_version) do nothing""", userId, version, reportJson) == 1;
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("stored report is unreadable", e);
        }
    }
}
