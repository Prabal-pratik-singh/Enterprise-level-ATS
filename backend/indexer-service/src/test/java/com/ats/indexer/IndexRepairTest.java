package com.ats.indexer;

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

    @Test
    @SuppressWarnings("unchecked")
    void failedApplicationsAreIndexedAgainAndMarkedRepaired() {
        failedEarlier(List.of(sanjay, sneha));
        List<ObjectNode> docs = List.of(doc(sanjay), doc(sneha));
        when(documents.load(List.of(sanjay, sneha))).thenReturn(docs);

        assertThat(repair.repair()).isEqualTo(2);

        verify(search).bulkIndex(docs);
        ArgumentCaptor<List<ApplicationEvent>> saved = ArgumentCaptor.forClass(List.class);
        verify(auditTrail).saveAll(saved.capture());
        assertThat(saved.getValue()).extracting(ApplicationEvent::getApplicationId).containsExactly(sanjay, sneha);
        assertThat(saved.getValue()).extracting(ApplicationEvent::getEventType).containsOnly("INDEX_REPAIRED");
    }

    @Test
    void whileOpenSearchIsStillDownNothingIsMarkedSoTheNextRunTriesAgain() {
        failedEarlier(List.of(sanjay));
        when(documents.load(List.of(sanjay))).thenReturn(List.of(doc(sanjay)));
        doThrow(new IllegalStateException("OpenSearch call failed")).when(search).bulkIndex(anyList());

        assertThat(repair.repair()).isZero();

        verify(auditTrail, never()).saveAll(anyList());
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
