package com.ats.classifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.ats.events.EventEnvelope;
import com.ats.events.OutboxPublisher;
import com.ats.events.ProcessedEvents;
import com.ats.events.Topics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Replaces one subject's top roles in a single transaction (upsert the new ones, drop the rest — safe if
 * the backfill and a live event touch the same subject at once). A profile's new roles are announced as
 * profile.classified through the outbox, in the same transaction.
 */
@Service
public class RoleFitWriter {

    public static final String APPLICATION = "APPLICATION";
    public static final String PROFILE = "PROFILE";

    private final JdbcTemplate jdbc;
    private final ProcessedEvents processed;
    private final OutboxPublisher outbox;
    private final ObjectMapper mapper;

    public RoleFitWriter(JdbcTemplate jdbc, ProcessedEvents processed, OutboxPublisher outbox, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.processed = processed;
        this.outbox = outbox;
        this.mapper = mapper;
    }

    /** eventId / consumer: the ledger claim of a Kafka event (both null for the backfill). False = a duplicate. */
    @Transactional
    public boolean replace(UUID eventId, String consumer, String subjectType, UUID subjectId, List<RoleFit> fits) {
        if (eventId != null && !processed.markProcessed(eventId, consumer)) {
            return false;   // a redelivery, or a parallel instance did it
        }
        jdbc.batchUpdate("""
                        insert into role_fits (subject_type, subject_id, role_id, fit, evidence, computed_at)
                        values (?, ?, ?, ?, ?::jsonb, now())
                        on conflict (subject_type, subject_id, role_id)
                        do update set fit = excluded.fit, evidence = excluded.evidence, computed_at = excluded.computed_at""",
                fits.stream().map(fit -> new Object[] {subjectType, subjectId, fit.roleId(), fit.fit(), json(fit.evidence())})
                        .toList());
        List<Object> args = new ArrayList<>(List.of(subjectType, subjectId));
        String others = "";
        if (!fits.isEmpty()) {
            fits.forEach(fit -> args.add(fit.roleId()));
            others = " and role_id not in (" + String.join(",", Collections.nCopies(fits.size(), "?")) + ")";
        }
        jdbc.update("delete from role_fits where subject_type = ? and subject_id = ?" + others, args.toArray());
        if (PROFILE.equals(subjectType)) {
            outbox.appendForSubject(Topics.PROFILE_CLASSIFIED, EventEnvelope.PROFILE, subjectId, Map.of(
                    "top_role", fits.isEmpty() ? "" : fits.get(0).roleId(),
                    "roles", fits.size()));
        }
        return true;
    }

    private String json(RoleFit.Evidence evidence) {
        try {
            return mapper.writeValueAsString(evidence);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not write the evidence", e);
        }
    }
}
