package com.ats.classifier;

import java.util.List;
import java.util.Optional;

import com.ats.events.EventEnvelope;
import com.ats.events.ProcessedEvents;
import com.ats.events.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * profile.embedded (a new resume was read, or the candidate fixed their profile) → the profile's top 5
 * roles, then profile.classified. Idempotent through processed_events ("classifier-profile").
 */
@Component
public class ProfileEmbeddedConsumer {

    static final String CONSUMER_NAME = "classifier-profile";

    private static final Logger log = LoggerFactory.getLogger(ProfileEmbeddedConsumer.class);

    private final ObjectMapper mapper;
    private final ProcessedEvents processed;
    private final Subjects subjects;
    private final ArchetypeStore store;
    private final RoleClassifier classifier;
    private final RoleFitWriter writer;

    public ProfileEmbeddedConsumer(ObjectMapper mapper, ProcessedEvents processed, Subjects subjects,
                                   ArchetypeStore store, RoleClassifier classifier, RoleFitWriter writer) {
        this.mapper = mapper;
        this.processed = processed;
        this.subjects = subjects;
        this.store = store;
        this.classifier = classifier;
        this.writer = writer;
    }

    @KafkaListener(topics = Topics.PROFILE_EMBEDDED, groupId = "classifier-profile")
    public void handle(String message) throws Exception {
        EventEnvelope event = mapper.readValue(message, EventEnvelope.class);
        if (event.subjectId() == null || processed.alreadyProcessed(event.eventId(), CONSUMER_NAME)) {
            return;
        }
        Optional<Subjects.Subject> subject = subjects.profile(event.subjectId());
        if (subject.isEmpty()) {
            log.warn("profile.embedded for account {} but no read profile — nothing to classify", event.subjectId());
            return;
        }
        List<RoleFit> fits = classifier.topFits(store.archetypes(), subject.get().skills(), subject.get().cosines());
        if (writer.replace(event.eventId(), CONSUMER_NAME, RoleFitWriter.PROFILE, event.subjectId(), fits)) {
            log.info("classified the profile of account {}: best {} {}", event.subjectId(), fits.get(0).roleId(),
                    fits.get(0).fit());
        }
    }
}
