package com.ats.indexer;

import java.net.ConnectException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.ats.domain.ApplicationEvent;
import com.ats.domain.ApplicationEventRepository;
import com.ats.search.OpenSearchClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Applications the indexer gave up on while OpenSearch was down are indexed again once it is back —
 * from Postgres, so it works long after Kafka has deleted the original events.
 */
class IndexRepairTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CandidateDocuments documents = mock(CandidateDocuments.class);
    private final OpenSearchClient search = mock(OpenSearchClient.class);
    private final ApplicationEventRepository auditTrail = mock(ApplicationEventRepository.class);
    private final IndexRepair repair = new IndexRepair(jdbc, documents, search, auditTrail);

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID sanjay = UUID.randomUUID();
    private final UUID sneha = UUID.randomUUID();

    private void failedEarlier(List<UUID> applicationIds) {
        when(jdbc.queryForList(anyString(), eq(UUID.class))).thenReturn(applicationIds);
    }

    private ObjectNode doc(UUID applicationId) {
        return mapper.createObjectNode().put("application_id", applicationId.toString());
    }

    /** What OpenSearchClient throws when OpenSearch does not answer at all. */
    private static IllegalStateException noAnswer() {
        return new IllegalStateException("OpenSearch call failed: http://opensearch:9200/_bulk",
                new ConnectException("Connection refused"));
    }

    /** What OpenSearchClient throws when OpenSearch answers but refuses a document (HTTP 200, failed item). */
    private static IllegalStateException refused() {
        return new IllegalStateException("bulk index had failures: mapper_parsing_exception: failed to parse field");
    }

    @SuppressWarnings("unchecked")
    private List<ApplicationEvent> savedMarks() {
        ArgumentCaptor<List<ApplicationEvent>> saved = ArgumentCaptor.forClass(List.class);
        verify(auditTrail).saveAll(saved.capture());
        return saved.getValue();
    }

    @Test
    void failedApplicationsAreIndexedAgainAndMarkedRepaired() {
        failedEarlier(List.of(sanjay, sneha));
        List<ObjectNode> docs = List.of(doc(sanjay), doc(sneha));
        when(documents.load(List.of(sanjay, sneha))).thenReturn(docs);

        assertThat(repair.repair()).isEqualTo(2);

        verify(search).bulkIndex(docs);
        assertThat(savedMarks()).extracting(ApplicationEvent::getApplicationId).containsExactly(sanjay, sneha);
        assertThat(savedMarks()).extracting(ApplicationEvent::getEventType).containsOnly("INDEX_REPAIRED");
    }

    @Test
    void whileOpenSearchIsStillDownNothingIsMarkedSoTheNextRunTriesAgain() {
        failedEarlier(List.of(sanjay, sneha));
        when(documents.load(List.of(sanjay, sneha))).thenReturn(List.of(doc(sanjay), doc(sneha)));
        doThrow(noAnswer()).when(search).bulkIndex(anyList());

        assertThat(repair.repair()).isZero();

        verify(search, times(1)).bulkIndex(anyList());   // not asked again one by one: it is down, not refusing
        verify(auditTrail, never()).saveAll(anyList());
    }

    @Test
    void aDocumentOpenSearchRefusesDoesNotHoldBackTheOthers() {
        failedEarlier(List.of(sanjay, sneha));
        List<ObjectNode> docs = List.of(doc(sanjay), doc(sneha));
        when(documents.load(List.of(sanjay, sneha))).thenReturn(docs);
        doThrow(refused()).when(search).bulkIndex(docs);
        doThrow(refused()).when(search).bulkIndex(List.of(doc(sanjay)));

        assertThat(repair.repair()).isEqualTo(1);

        verify(search).bulkIndex(List.of(doc(sneha)));   // one by one, to find out which one was refused
        assertThat(savedMarks()).extracting(ApplicationEvent::getApplicationId).containsExactly(sneha);   // sanjay stays queued
    }

    @Test
    void aRefusedDocumentDoesNotStopTheNextBatch() {
        List<UUID> backlog = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            backlog.add(UUID.randomUUID());
        }
        failedEarlier(backlog);
        ObjectNode bad = doc(backlog.get(0));
        when(documents.load(anyCollection())).thenReturn(List.of(bad), List.of(doc(backlog.get(599))));
        doThrow(refused()).when(search).bulkIndex(List.of(bad));

        assertThat(repair.repair()).isEqualTo(599);   // every one but the refused one, in both batches

        verify(auditTrail, times(2)).saveAll(anyList());
    }

    @Test
    void theRepairMarkIsDatedBeforePostgresIsReadSoAFailureRecordedMeanwhileStaysOpen() {
        failedEarlier(List.of(sanjay));
        Instant[] readAt = new Instant[1];
        when(documents.load(List.of(sanjay))).thenAnswer(call -> {
            readAt[0] = Instant.now();
            Thread.sleep(5);   // an INDEX_FAILED written in here may be about a change this read missed
            return List.of(doc(sanjay));
        });

        repair.repair();

        assertThat(savedMarks().get(0).getCreatedAt()).isBeforeOrEqualTo(readAt[0]);
    }

    @Test
    void nothingFailedMeansNothingToDo() {
        failedEarlier(List.of());

        assertThat(repair.repair()).isZero();

        verifyNoInteractions(documents, search, auditTrail);
    }

    @Test
    void aLongBacklogGoesInBatchesOfANormalIndexerBatch() {
        List<UUID> backlog = new ArrayList<>();
        for (int i = 0; i < 1_200; i++) {
            backlog.add(UUID.randomUUID());
        }
        failedEarlier(backlog);
        when(documents.load(anyCollection())).thenReturn(List.of(doc(sanjay)));

        assertThat(repair.repair()).isEqualTo(1_200);

        verify(search, times(3)).bulkIndex(anyList());   // 500 + 500 + 200
        verify(auditTrail, times(3)).saveAll(anyList());
    }
}
