package com.ats.embedder;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.ats.domain.CandidateProfile;
import com.ats.domain.CandidateProfileRepository;
import com.ats.embedding.EmbeddingClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Catch-up for applications whose embedding failed (Ollama down): the consumer retries, the DLQ bookkeeper
 * writes EMBED_FAILED — and nothing embedded them again, so they stayed out of semantic search and their
 * role fits used skills only. Every 5 minutes this job embeds up to BATCH of them from Postgres and records
 * the result exactly like a normal run (vector + EMBEDDED audit row + resume.embedded), so the indexer and
 * the classifier catch up by themselves. The vector itself is the "done" mark. While Ollama is still down
 * the run stops at the first failure and the next run tries again; an application Ollama answers "no" to
 * is skipped until the next run, so it never holds back the others.
 */
@Component
public class EmbedRepair {

    static final int BATCH = 500;   // ~0.3 s each on CPU: a run stays a few minutes at most

    private static final Logger log = LoggerFactory.getLogger(EmbedRepair.class);

    // failed earlier and still without a vector (in-flight applications have no EMBED_FAILED row)
    private static final String STILL_MISSING = """
            select p.application_id, a.job_id
            from candidate_profiles p
            join applications a on a.id = p.application_id
            where p.embedding is null
              and exists (select 1 from application_events e
                          where e.application_id = p.application_id and e.event_type = 'EMBED_FAILED')
            order by a.created_at
            limit %d""".formatted(BATCH);

    private final JdbcTemplate jdbc;
    private final CandidateProfileRepository profiles;
    private final EmbeddingClient embeddings;
    private final EmbeddingRecorder recorder;
    private final ObjectMapper mapper;

    public EmbedRepair(JdbcTemplate jdbc, CandidateProfileRepository profiles, EmbeddingClient embeddings,
                       EmbeddingRecorder recorder, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.profiles = profiles;
        this.embeddings = embeddings;
        this.recorder = recorder;
        this.mapper = mapper;
    }

    /** Returns how many applications got their vector in this run. */
    @Scheduled(initialDelayString = "${embedder.repair.initial-delay:PT1M}",
               fixedDelayString = "${embedder.repair.every:PT5M}")
    public int repair() {
        List<Map<String, Object>> missing = jdbc.queryForList(STILL_MISSING);
        int repaired = 0;
        for (Map<String, Object> row : missing) {
            UUID applicationId = (UUID) row.get("application_id");
            try {
                CandidateProfile profile = profiles.findByApplicationId(applicationId).orElse(null);
                if (profile == null) {
                    continue;
                }
                String text = ProfileText.of(mapper.readTree(profile.getProfile()));
                float[] vector = embeddings.embedDocument(text);   // same text and model as a normal run
                if (recorder.recordRepair(profile, (UUID) row.get("job_id"), vector, text.length())) {
                    repaired++;
                }
            } catch (Exception e) {
                if (noAnswer(e)) {   // Ollama (or Postgres) is down: every other application would fail the same way
                    log.warn("embedding repair paused until the next run, {} application(s) still to do: {}",
                            missing.size() - repaired, e.getMessage());
                    break;
                }
                // only this application is the problem: the ones behind it must not wait for it
                log.warn("embedding repair skipped application {} until the next run: {}", applicationId, e.getMessage());
            }
        }
        if (repaired > 0) {
            log.info("embedded {} application(s) whose embedding had failed earlier", repaired);
        }
        return repaired;
    }

    /**
     * No answer at all (could not connect, timed out): EmbeddingClient keeps the network error as the cause.
     * An answer that says no (an HTTP error, a vector of the wrong size) has no cause.
     */
    static boolean noAnswer(Throwable e) {
        for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
            if (t instanceof IOException) {
                return true;
            }
        }
        return false;
    }
}
