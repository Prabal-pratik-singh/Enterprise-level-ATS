package com.ats.api;

import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A job page hears only its own job; the All candidates page hears every job over ONE stream — a browser
 * opens at most 6 connections to a site, so one stream per job (12 jobs) left no room for the page's data.
 */
class SseHubTest {

    private final SseHub hub = new SseHub();
    private final UUID backend = UUID.randomUUID();
    private final UUID android = UUID.randomUUID();

    @Test
    void aJobPageHearsOnlyItsOwnJob() {
        hub.register(backend);

        assertThat(hub.push(backend, Map.of("name", "Sanjay"))).isEqualTo(1);
        assertThat(hub.push(android, Map.of("name", "Sneha"))).isZero();
    }

    @Test
    void theAllCandidatesPageHearsEveryJobOverOneStream() {
        hub.registerAllJobs();
        hub.register(backend);

        assertThat(hub.push(backend, Map.of("name", "Sanjay"))).isEqualTo(2);   // the job page + the all-jobs page
        assertThat(hub.push(android, Map.of("name", "Sneha"))).isEqualTo(1);   // the all-jobs page only
    }

    @Test
    void anAllJobsEventSaysWhichJobTheCandidateBelongsTo() throws Exception {
        String json = new ObjectMapper().writeValueAsString(new SseHub.JobCandidate(android, Map.of("name", "Sneha")));

        assertThat(json).isEqualTo("{\"jobId\":\"" + android + "\",\"candidate\":{\"name\":\"Sneha\"}}");
    }
}
