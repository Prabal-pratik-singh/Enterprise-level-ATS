package com.ats.candidate;

import java.util.UUID;

import com.ats.candidate.MyApplicationsController.CandidateFacingStatus;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.Candidate;
import com.ats.domain.CandidateRepository;
import com.ats.events.EventEnvelope;
import com.ats.events.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * The live tracker (C5): when one of a candidate's applications moves — its resume read, scored,
 * flagged, decided — the candidate's open pages get an "application" event and reload the timeline.
 * The status sent is the candidate-facing one, so a fraud flag reads IN_REVIEW like any review.
 * A parse failure has no topic (the parser only records it); the page shows it on its next load.
 */
@Component
public class MyApplicationEventsListener {

    /** {"applicationId": "...", "status": "IN_REVIEW"} */
    public record ApplicationUpdate(UUID applicationId, CandidateFacingStatus status) {
    }

    private static final Logger log = LoggerFactory.getLogger(MyApplicationEventsListener.class);

    private final ObjectMapper mapper;
    private final ProfileSseHub hub;
    private final ApplicationRepository applications;
    private final CandidateRepository candidates;

    public MyApplicationEventsListener(ObjectMapper mapper, ProfileSseHub hub, ApplicationRepository applications,
                                       CandidateRepository candidates) {
        this.mapper = mapper;
        this.hub = hub;
        this.applications = applications;
        this.candidates = candidates;
    }

    // latest offsets, no ledger: only pages open right now matter, and a repeated push is harmless
    @KafkaListener(topics = {Topics.RESUME_PARSED, Topics.APPLICATION_SCORED, Topics.APPLICATION_FLAGGED,
            Topics.SHORTLIST_UPDATED},
            groupId = "api-candidate-sse",
            properties = "auto.offset.reset=latest")
    public void onApplicationEvent(String message) {
        if (!hub.anyoneWatching()) {
            return;   // the usual case under load: no candidate page is open, so no database lookups
        }
        try {
            EventEnvelope event = mapper.readValue(message, EventEnvelope.class);
            if (event.applicationId() == null) {
                return;
            }
            applications.findById(event.applicationId()).ifPresent(app -> candidates.findById(app.getCandidateId())
                    .map(Candidate::getUserId)                // null while unclaimed: nobody to tell
                    .filter(hub::watched)
                    .ifPresent(userId -> hub.push(userId, "application", new ApplicationUpdate(app.getId(),
                            MyApplicationsController.forCandidate(app.getStatus())))));
        } catch (Exception e) {
            log.warn("application SSE push failed: {}", e.getMessage());   // never poison the topic
        }
    }
}
