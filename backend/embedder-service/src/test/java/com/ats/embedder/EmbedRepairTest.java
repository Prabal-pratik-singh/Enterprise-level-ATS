package com.ats.embedder;

import java.net.ConnectException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.ats.domain.ApplicationEvent;
import com.ats.domain.ApplicationEventRepository;
import com.ats.domain.CandidateProfile;
import com.ats.domain.CandidateProfileRepository;
import com.ats.embedding.EmbeddingClient;
import com.ats.events.OutboxPublisher;
import com.ats.events.ProcessedEvents;
import com.ats.events.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Applications whose embedding failed while Ollama was down get their vector later — from Postgres,
 * so it works long after Kafka has deleted the original events — and are announced like any other.
 */
class EmbedRepairTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CandidateProfileRepository profiles = mock(CandidateProfileRepository.class);
    private final EmbeddingClient embeddings = mock(EmbeddingClient.class);
    private final EmbeddingRecorder recorder = mock(EmbeddingRecorder.class);
    private final EmbedRepair repair = new EmbedRepair(jdbc, profiles, embeddings, recorder, mapper);

    private final UUID backendJob = UUID.randomUUID();
    private final UUID sanjay = UUID.randomUUID();
    private final UUID sneha = UUID.randomUUID();

    private void missingVectors(UUID... applicationIds) {
        when(jdbc.queryForList(anyString())).thenReturn(java.util.Arrays.stream(applicationIds)
                .map(id -> Map.<String, Object>of("application_id", id, "job_id", backendJob)).toList());
    }

    private CandidateProfile profileOf(UUID applicationId) {
        return profileOf(applicationId, "{\"skills\": [\"java\", \"kafka\"]}");
    }

    private CandidateProfile profileOf(UUID applicationId, String profileJson) {
        CandidateProfile profile = new CandidateProfile(applicationId, UUID.randomUUID(), profileJson, 0.6);
        when(profiles.findByApplicationId(applicationId)).thenReturn(Optional.of(profile));
        return profile;
    }

    @Test
    void anApplicationWhoseEmbeddingFailedGetsItsVectorNow() {
        missingVectors(sanjay);
        CandidateProfile profile = profileOf(sanjay);
        when(embeddings.embedDocument(anyString())).thenReturn(new float[768]);
        when(recorder.recordRepair(eq(profile), eq(backendJob), any(float[].class), anyInt())).thenReturn(true);

        assertThat(repair.repair()).isEqualTo(1);

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(embeddings).embedDocument(text.capture());
        assertThat(text.getValue()).contains("java, kafka");   // the same text a normal run embeds
        verify(recorder).recordRepair(eq(profile), eq(backendJob), any(float[].class), anyInt());
    }

    @Test
    void whileOllamaIsStillDownTheRunStopsAndRecordsNothing() {
        missingVectors(sanjay, sneha);
        profileOf(sanjay);
        profileOf(sneha);
        when(embeddings.embedDocument(anyString())).thenThrow(new IllegalStateException(   // what the client throws
                "embedding call failed: http://ollama:11434", new ConnectException("Connection refused")));

        assertThat(repair.repair()).isZero();

        verify(embeddings, times(1)).embedDocument(anyString());   // no point asking again for the next one
        verifyNoInteractions(recorder);
    }

    @Test
    void anApplicationOllamaRefusesDoesNotHoldBackTheOthers() {
        missingVectors(sanjay, sneha);   // sanjay applied first, so he is first in line
        profileOf(sanjay, "{\"skills\": [\"java\"]}");
        CandidateProfile snehas = profileOf(sneha, "{\"skills\": [\"python\"]}");
        when(embeddings.embedDocument(contains("java")))   // Ollama answered, but said no to this one text
                .thenThrow(new IllegalStateException("embedding failed: HTTP 500 — input too long"));
        when(embeddings.embedDocument(contains("python"))).thenReturn(new float[768]);
        when(recorder.recordRepair(eq(snehas), eq(backendJob), any(float[].class), anyInt())).thenReturn(true);

        assertThat(repair.repair()).isEqualTo(1);

        verify(recorder).recordRepair(eq(snehas), eq(backendJob), any(float[].class), anyInt());
    }

    @Test
    void nothingMissingMeansNothingToDo() {
        missingVectors();

        assertThat(repair.repair()).isZero();

        verifyNoInteractions(profiles, embeddings, recorder);
    }

    // ---- the recorder's repair write: the same writes as a normal run, but only if the vector is still missing

    private final ProcessedEvents processed = mock(ProcessedEvents.class);
    private final ApplicationEventRepository auditTrail = mock(ApplicationEventRepository.class);
    private final OutboxPublisher outbox = mock(OutboxPublisher.class);
    private final EmbeddingRecorder realRecorder =
            new EmbeddingRecorder(processed, jdbc, auditTrail, outbox, embeddings, mapper);

    @Test
    void aRepairedVectorIsAuditedAndAnnouncedSoTheIndexerAndClassifierCatchUp() {
        CandidateProfile profile = new CandidateProfile(sanjay, UUID.randomUUID(), "{}", 0.6);
        when(jdbc.update(anyString(), (Object) any(), (Object) any())).thenReturn(1);
        when(embeddings.model()).thenReturn("nomic-embed-text");

        assertThat(realRecorder.recordRepair(profile, backendJob, new float[768], 120)).isTrue();

        ArgumentCaptor<ApplicationEvent> audit = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(auditTrail).save(audit.capture());
        assertThat(audit.getValue().getEventType()).isEqualTo("EMBEDDED");
        assertThat(audit.getValue().getDetails()).contains("\"repair\":true");
        verify(outbox).append(eq(Topics.RESUME_EMBEDDED), eq(sanjay), eq(backendJob), anyMap());
    }

    @Test
    void aVectorWrittenMeanwhileIsNotAnnouncedTwice() {
        CandidateProfile profile = new CandidateProfile(sanjay, UUID.randomUUID(), "{}", 0.6);
        when(jdbc.update(anyString(), (Object) any(), (Object) any())).thenReturn(0);   // a normal run got there first

        assertThat(realRecorder.recordRepair(profile, backendJob, new float[768], 120)).isFalse();

        // the guard is in the UPDATE itself, so a normal run and a repair can never both write
        verify(jdbc).update(contains("embedding is null"), (Object) any(), (Object) any());
        verify(auditTrail, never()).save(any());
        verifyNoInteractions(outbox);
    }
}
