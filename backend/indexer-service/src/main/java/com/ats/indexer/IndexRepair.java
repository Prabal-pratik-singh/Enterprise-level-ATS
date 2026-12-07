package com.ats.indexer;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.ats.domain.ApplicationEvent;
import com.ats.domain.ApplicationEventRepository;
import com.ats.search.OpenSearchClient;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Catch-up for applications the indexer gave up on. While OpenSearch is down, ChangeEventsConsumer retries
 * 4 times in ~3 s and IndexFailureConsumer then writes an INDEX_FAILED row — nothing indexed those
 * applications again, and a Kafka replay only reaches back as far as the topics' 30-day retention.
 * Every 5 minutes this job re-reads each such application from Postgres (the truth), writes it into the
 * index and records INDEX_REPAIRED. While OpenSearch is still down it records nothing, so the next run
 * simply tries again. A document OpenSearch answers "no" to is left for the next run without holding
 * back the others.
 */
@Component
public class IndexRepair {

    static final int CHUNK = 500;   // the size of a normal indexer batch

    private static final Logger log = LoggerFactory.getLogger(IndexRepair.class);

    // failed, and not indexed again since (a failure after a repair needs a new repair)
    private static final String STILL_FAILED = """
            select distinct f.application_id from application_events f
            where f.event_type = 'INDEX_FAILED'
              and not exists (select 1 from application_events r
                              where r.application_id = f.application_id
                                and r.event_type = 'INDEX_REPAIRED'
                                and r.created_at > f.created_at)
            """;

    private final JdbcTemplate jdbc;
    private final CandidateDocuments documents;
    private final OpenSearchClient search;
    private final ApplicationEventRepository auditTrail;

    public IndexRepair(JdbcTemplate jdbc, CandidateDocuments documents, OpenSearchClient search,
                       ApplicationEventRepository auditTrail) {
        this.jdbc = jdbc;
        this.documents = documents;
        this.search = search;
        this.auditTrail = auditTrail;
    }

    /** Returns how many applications were indexed again (0 when none failed or OpenSearch is still down). */
    @Scheduled(initialDelayString = "${indexer.repair.initial-delay:PT1M}",
               fixedDelayString = "${indexer.repair.every:PT5M}")
    public int repair() {
        List<UUID> failed = jdbc.queryForList(STILL_FAILED, UUID.class);
        int repaired = 0;
        for (int from = 0; from < failed.size(); from += CHUNK) {
            List<UUID> chunk = failed.subList(from, Math.min(from + CHUNK, failed.size()));
            // dated BEFORE Postgres is read: an INDEX_FAILED written after this moment may be about a change
            // this read missed, so it must stay newer than the mark and get its own repair
            List<ApplicationEvent> marks = chunk.stream()
                    .map(id -> new ApplicationEvent(id, "INDEX_REPAIRED", "{}"))
                    .toList();
            Set<UUID> refused;
            try {
                refused = index(documents.load(chunk));   // fresh from Postgres
            } catch (RuntimeException e) {   // OpenSearch (or Postgres) did not answer: the rest would fail too
                log.warn("index repair paused until the next run, {} application(s) still to do: {}",
                        failed.size() - repaired, e.getMessage());
                return repaired;
            }
            List<ApplicationEvent> done = marks.stream()
                    .filter(mark -> !refused.contains(mark.getApplicationId()))
                    .toList();
            auditTrail.saveAll(done);
            repaired += done.size();
        }
        if (repaired > 0) {
            log.info("re-indexed {} application(s) that had failed to index earlier", repaired);
        }
        return repaired;
    }

    /**
     * Writes the documents in one bulk request and returns the applications OpenSearch refused; throws when
     * OpenSearch does not answer at all. Only when the bulk request reports a refused document does it go
     * one by one, to find out which — so every other document still counts as repaired.
     */
    private Set<UUID> index(List<ObjectNode> docs) {
        if (docs.isEmpty()) {
            return Set.of();
        }
        try {
            search.bulkIndex(docs);
            return Set.of();
        } catch (RuntimeException e) {
            if (noAnswer(e)) {
                throw e;
            }
        }
        Set<UUID> refused = new HashSet<>();
        String firstReason = null;
        for (ObjectNode doc : docs) {
            try {
                search.bulkIndex(List.of(doc));
            } catch (RuntimeException e) {
                if (noAnswer(e)) {
                    throw e;
                }
                refused.add(UUID.fromString(doc.path("application_id").asText()));
                if (firstReason == null) {
                    firstReason = e.getMessage();
                }
            }
        }
        if (!refused.isEmpty()) {
            log.warn("index repair: OpenSearch refused {} application(s), they stay queued for the next run: {}",
                    refused.size(), firstReason);
        }
        return refused;
    }

    /**
     * No answer at all (could not connect, timed out): OpenSearchClient keeps the network error as the cause.
     * An answer that says no (an HTTP error, a refused document) has no cause.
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
