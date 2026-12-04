package com.ats.candidate;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/candidate/feedback — the signed-in candidate's latest feedback report (C4), written by the
 * feedback service: {"available": true, "createdAt": ..., "report": {...}}, or {"available": false}.
 */
@RestController
@RequestMapping("/api/candidate/feedback")
public class FeedbackController {

    public record LatestFeedback(boolean available, String createdAt, JsonNode report) {
        static final LatestFeedback NONE = new LatestFeedback(false, null, null);
    }

    /** feedback_reports, read-only here. */
    @Component
    public static class Reports {

        private final JdbcTemplate jdbc;
        private final ObjectMapper mapper;

        public Reports(JdbcTemplate jdbc, ObjectMapper mapper) {
            this.jdbc = jdbc;
            this.mapper = mapper;
        }

        public LatestFeedback latest(UUID userId) {
            List<LatestFeedback> rows = jdbc.query("""
                            select created_at, report::text from feedback_reports where candidate_id = ?
                             order by resume_version desc limit 1""",
                    (rs, row) -> new LatestFeedback(true, rs.getTimestamp(1).toInstant().toString(), read(rs.getString(2))),
                    userId);
            return rows.isEmpty() ? LatestFeedback.NONE : rows.get(0);
        }

        private JsonNode read(String json) {
            try {
                return mapper.readTree(json);
            } catch (Exception e) {
                throw new IllegalStateException("stored feedback report is unreadable", e);
            }
        }
    }

    private final Reports reports;

    public FeedbackController(Reports reports) {
        this.reports = reports;
    }

    @GetMapping
    public LatestFeedback mine(@AuthenticationPrincipal Jwt token) {
        return reports.latest(UUID.fromString(token.getSubject()));
    }
}
