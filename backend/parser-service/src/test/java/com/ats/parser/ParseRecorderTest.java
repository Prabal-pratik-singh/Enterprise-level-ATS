package com.ats.parser;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.ats.domain.Application;
import com.ats.domain.ApplicationEvent;
import com.ats.domain.ApplicationEventRepository;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.ApplicationStatus;
import com.ats.domain.Resume;
import com.ats.domain.ResumeRepository;
import com.ats.events.EventEnvelope;
import com.ats.events.OutboxPublisher;
import com.ats.events.ProcessedEvents;
import com.ats.events.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/** An application's resume read (again): the status moves on — unless a person already decided. */
class ParseRecorderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final ProcessedEvents processed = mock(ProcessedEvents.class);
    private final ResumeRepository resumes = mock(ResumeRepository.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final ApplicationEventRepository auditTrail = mock(ApplicationEventRepository.class);
    private final OutboxPublisher outbox = mock(OutboxPublisher.class);
    private final ParseRecorder recorder = new ParseRecorder(processed, resumes, applications, auditTrail, outbox, mapper);

    private final Application app = new Application(UUID.randomUUID(), UUID.randomUUID());
    private final Resume resume = new Resume(app.getId(), 1,
            "resumes/" + app.getJobId() + "/" + app.getId() + "/v1/resume.pdf", "application/pdf", 2731L, "e906c05c");
    private final ParsedDocument doc = ParsedDocument.tika("Kabir Verma — Java, Spring Boot, Kafka", 1);

    private EventEnvelope uploaded() {
        return new EventEnvelope(UUID.randomUUID(), Topics.RESUME_UPLOADED, Instant.now(), app.getId(), app.getJobId(),
                EventEnvelope.APPLICATION, app.getId(),
                mapper.createObjectNode().put("resume_id", resume.getId().toString()), 1);
    }

    @BeforeEach
    void aNewEventForAKnownApplication() {
        when(processed.markProcessed(any(), anyString())).thenReturn(true);
        when(applications.findById(app.getId())).thenReturn(Optional.of(app));
        when(resumes.findById(resume.getId())).thenReturn(Optional.of(resume));
    }

    @Test
    void aNewApplicationMovesToParsed() {
        recorder.recordSuccess(uploaded(), resume, doc, "parsed.json");

        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.PARSED);
        assertThat(auditDetails("PARSED")).contains("\"status_kept\":\"\"");
    }

    @Test
    void readingARejectedApplicationAgainKeepsTheRecruitersDecision() {
        app.transitionTo(ApplicationStatus.REJECTED);   // a recruiter's decision

        recorder.recordSuccess(uploaded(), resume, doc, "parsed.json");

        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.REJECTED);
        assertThat(auditDetails("PARSED")).contains("\"status_kept\":\"REJECTED\"");
        verify(outbox).append(eq(Topics.RESUME_PARSED), eq(app.getId()), eq(app.getJobId()), anyMap());   // data flows on
    }

    @Test
    void aShortlistSurvivesAFailedReRead() {
        app.transitionTo(ApplicationStatus.SHORTLISTED);

        recorder.recordFailure(uploaded(), "the PDF is damaged");

        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
        assertThat(auditDetails("PARSE_FAILED")).contains("\"status_kept\":\"SHORTLISTED\"");
    }

    private String auditDetails(String eventType) {
        ArgumentCaptor<ApplicationEvent> saved = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(auditTrail, atLeastOnce()).save(saved.capture());
        return saved.getAllValues().stream().filter(e -> e.getEventType().equals(eventType))
                .findFirst().orElseThrow().getDetails();
    }
}
