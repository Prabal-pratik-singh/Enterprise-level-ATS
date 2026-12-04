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

/** resume.embedded → an application's top 5 roles. Idempotent through processed_events ("classifier"). */
@Component
public class ResumeEmbeddedConsumer {

    static final String CONSUMER_NAME = "classifier";

    private static final Logger log = LoggerFactory.getLogger(ResumeEmbeddedConsumer.class);

    private final ObjectMapper mapper;
    private final ProcessedEvents processed;
    private final Subjects subjects;
    private final ArchetypeStore store;
    private final RoleClassifier classifier;
    private final RoleFitWriter writer;

    public ResumeEmbeddedConsumer(ObjectMapper mapper, ProcessedEvents processed, Subjects subjects,
                                  ArchetypeStore store, RoleClassifier classifier, RoleFitWriter writer) {
        this.mapper = mapper;
        this.processed = processed;
        this.subjects = subjects;
        this.store = store;
        this.classifier = classifier;
        this.writer = writer;
    }

    @KafkaListener(topics = Topics.RESUME_EMBEDDED, groupId = "classifier")
    public void handle(String message) throws Exception {
        EventEnvelope event = mapper.readValue(message, EventEnvelope.class);
        if (event.applicationId() == null || processed.alreadyProcessed(event.eventId(), CONSUMER_NAME)) {
            return;
        }
        Optional<Subjects.Subject> subject = subjects.application(event.applicationId());
        if (subject.isEmpty()) {
            log.warn("resume.embedded for application {} but no read resume — nothing to classify", event.applicationId());
            return;
        }
        List<RoleFit> fits = classifier.topFits(store.archetypes(), subject.get().skills(), subject.get().cosines());
        if (writer.replace(event.eventId(), CONSUMER_NAME, RoleFitWriter.APPLICATION, event.applicationId(), fits)) {
            log.info("classified application {}: best {} {}", event.applicationId(), fits.get(0).roleId(), fits.get(0).fit());
        }
    }
}
