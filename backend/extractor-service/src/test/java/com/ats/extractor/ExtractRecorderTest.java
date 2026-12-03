package com.ats.extractor;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.ats.domain.Application;
import com.ats.domain.ApplicationEvent;
import com.ats.domain.ApplicationEventRepository;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.ApplicationStatus;
import com.ats.domain.Candidate;
import com.ats.domain.CandidateProfileRepository;
import com.ats.domain.CandidateRepository;
import com.ats.events.EventEnvelope;
import com.ats.events.OutboxPublisher;
import com.ats.events.ProcessedEvents;
import com.ats.events.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** An application's resume extracted (again): the status moves on — unless a person already decided. */
class ExtractRecorderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ProcessedEvents processed = mock(ProcessedEvents.class);
    private final CandidateProfileRepository profiles = mock(CandidateProfileRepository.class);
    private final CandidateRepository candidates = mock(CandidateRepository.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final ApplicationEventRepository auditTrail = mock(ApplicationEventRepository.class);
    private final OutboxPublisher outbox = mock(OutboxPublisher.class);
    private final ExtractRecorder recorder =
            new ExtractRecorder(processed, profiles, candidates, applications, auditTrail, outbox, mapper);

    private final Candidate kabir = new Candidate("Kabir Verma", "kabir.verma@example.com", null);
    private final Application app = new Application(UUID.randomUUID(), kabir.getId());

    private EventEnvelope parsed() {
        return new EventEnvelope(UUID.randomUUID(), Topics.RESUME_PARSED, Instant.now(), app.getId(), app.getJobId(),
                EventEnvelope.APPLICATION, app.getId(), mapper.createObjectNode(), 1);
    }

    private ProfileExtractor.ExtractedProfile extracted() {
        ObjectNode profile = mapper.createObjectNode();
        profile.putArray("skills").add("java").add("kafka");
        return new ProfileExtractor.ExtractedProfile(profile, 0.8, 24, 2, "llm");
    }

    @BeforeEach
    void aNewEventForAKnownApplication() {
        when(processed.markProcessed(any(), anyString())).thenReturn(true);
        when(applications.findById(app.getId())).thenReturn(Optional.of(app));
        when(candidates.findById(kabir.getId())).thenReturn(Optional.of(kabir));
        when(profiles.findByApplicationId(app.getId())).thenReturn(Optional.empty());
    }

    @Test
    void aParsedApplicationMovesToExtracted() {
        app.transitionTo(ApplicationStatus.PARSED);

        recorder.recordSuccess(parsed(), extracted());

        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.EXTRACTED);
        assertThat(auditDetails("EXTRACTED")).contains("\"status_kept\":\"\"");
    }

    @Test
    void extractingARejectedApplicationAgainKeepsTheRecruitersDecision() {
        app.transitionTo(ApplicationStatus.REJECTED);   // a recruiter's decision

        recorder.recordSuccess(parsed(), extracted());

        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(auditDetails("EXTRACTED")).contains("\"status_kept\":\"REJECTED\"");
        verify(outbox).append(eq(Topics.RESUME_EXTRACTED), eq(app.getId()), eq(app.getJobId()), anyMap());   // data flows on
    }

    @Test
    void aShortlistSurvivesARereadToo() {
        app.transitionTo(ApplicationStatus.SHORTLISTED);

        recorder.recordSuccess(parsed(), extracted());

        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
        assertThat(auditDetails("EXTRACTED")).contains("\"status_kept\":\"SHORTLISTED\"");
    }

    private String auditDetails(String eventType) {
        ArgumentCaptor<ApplicationEvent> saved = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(auditTrail, atLeastOnce()).save(saved.capture());
        return saved.getAllValues().stream().filter(e -> e.getEventType().equals(eventType))
                .findFirst().orElseThrow().getDetails();
    }
}
