package com.ats.indexer;

import java.util.List;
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
 * simply tries again.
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
            try {
                List<ObjectNode> docs = documents.load(chunk);   // fresh from Postgres
                if (!docs.isEmpty()) {
                    search.bulkIndex(docs);   // throws when OpenSearch is down or any document failed
                }
            } catch (RuntimeException e) {
                log.warn("index repair paused until the next run, {} application(s) still to do: {}",
                        failed.size() - repaired, e.getMessage());
                return repaired;
            }
            auditTrail.saveAll(chunk.stream()
                    .map(id -> new ApplicationEvent(id, "INDEX_REPAIRED", "{}"))
                    .toList());
            repaired += chunk.size();
        }
        if (repaired > 0) {
            log.info("re-indexed {} application(s) that had failed to index earlier", repaired);
        }
        return repaired;
    }
}
