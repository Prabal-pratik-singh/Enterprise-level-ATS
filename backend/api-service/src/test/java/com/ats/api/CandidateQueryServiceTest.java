package com.ats.api;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** The order of a job's candidate list, checked on the SQL the database is sent. */
class CandidateQueryServiceTest {

    private final List<String> sent = new ArrayList<>();
    private final JdbcTemplate jdbc = new JdbcTemplate() {   // records the SQL instead of running it
        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            sent.add(sql);
            return List.of();
        }
    };
    private final CandidateQueryService query = new CandidateQueryService(jdbc, new ObjectMapper());
    private final UUID backend = UUID.randomUUID();

    @Test
    void aStatusListIsNewestFirstSoThePageLimitDropsTheOldestNotTheNewest() {
        query.pageForJob(backend, "PARSE_FAILED", 0, 200);

        assertThat(sent.get(0)).contains("order by s.final_score desc nulls last, a.created_at desc");
    }

    @Test
    void theRankingStillBreaksTiesFirstComeFirstServed() {
        query.pageForJob(backend, null, 0, 200);

        assertThat(sent.get(0)).contains("order by s.final_score desc nulls last, a.created_at asc");
    }
}
