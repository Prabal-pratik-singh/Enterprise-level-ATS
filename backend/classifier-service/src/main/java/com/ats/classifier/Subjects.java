package com.ats.classifier;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.ats.profile.EffectiveProfile;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * What the classifier reads about a subject: its skills, and the raw similarity of its resume vector to
 * every role — computed by Postgres (pgvector's <=> is the cosine distance), so no vector is loaded here.
 * An application uses its resume as read; a profile uses the candidate's effective profile (their own
 * fixes included), the same text its vector was made from.
 */
@Component
public class Subjects {

    /** cosines: role id → raw similarity; null when the subject has no vector (its embedding failed). */
    public record Subject(UUID id, Set<String> skills, Map<String, Double> cosines) {
    }

    private static final String COSINES = """
            (select json_object_agg(r.id, 1 - (r.embedding <=> %1$s.embedding)) from role_archetypes r
              where r.embedding is not null and %1$s.embedding is not null)::text""";
    private static final UUID FIRST = new UUID(0, 0);

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final EffectiveProfile effectiveProfile;

    public Subjects(JdbcTemplate jdbc, ObjectMapper mapper, EffectiveProfile effectiveProfile) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.effectiveProfile = effectiveProfile;
    }

    public Optional<Subject> application(UUID applicationId) {
        return jdbc.query("select cp.application_id, cp.profile::text, " + COSINES.formatted("cp")
                        + " from candidate_profiles cp where cp.application_id = ?", this::applicationRow, applicationId)
                .stream().findFirst();
    }

    /** One page of applications whose resume was read but that have no role fits yet, after the given id. */
    public List<Subject> applicationsWithoutFits(UUID after, int limit) {
        return jdbc.query("select cp.application_id, cp.profile::text, " + COSINES.formatted("cp")
                        + " from candidate_profiles cp where cp.application_id > ? and not exists (select 1 from role_fits f"
                        + " where f.subject_type = 'APPLICATION' and f.subject_id = cp.application_id)"
                        + " order by cp.application_id limit ?",
                this::applicationRow, after == null ? FIRST : after, limit);
    }

    public Optional<Subject> profile(UUID userId) {
        return jdbc.query("select mp.user_id, mp.profile::text, mp.profile_overrides::text, " + COSINES.formatted("mp")
                        + " from candidate_master_profiles mp where mp.user_id = ? and mp.profile is not null",
                this::profileRow, userId).stream().findFirst();
    }

    public List<UUID> profilesWithoutFits() {
        return jdbc.queryForList("select mp.user_id from candidate_master_profiles mp where mp.profile is not null"
                + " and not exists (select 1 from role_fits f where f.subject_type = 'PROFILE' and f.subject_id = mp.user_id)",
                UUID.class);
    }

    private Subject applicationRow(ResultSet rs, int row) throws SQLException {
        return new Subject(rs.getObject(1, UUID.class), skillsOf(read(rs.getString(2))), cosines(rs.getString(3)));
    }

    private Subject profileRow(ResultSet rs, int row) throws SQLException {
        JsonNode effective = effectiveProfile.apply(read(rs.getString(2)), read(rs.getString(3)), YearMonth.now());
        return new Subject(rs.getObject(1, UUID.class), skillsOf(effective), cosines(rs.getString(4)));
    }

    /** Lower-cased, as every other skill comparison in the system. */
    static Set<String> skillsOf(JsonNode profile) {
        Set<String> skills = new HashSet<>();
        profile.path("skills").forEach(skill -> skills.add(skill.asText("").trim().toLowerCase(Locale.ROOT)));
        return skills;
    }

    private Map<String, Double> cosines(String json) {
        if (json == null) {
            return null;
        }
        Map<String, Double> byRole = new HashMap<>();
        read(json).properties().forEach(entry -> byRole.put(entry.getKey(), entry.getValue().asDouble()));
        return byRole;
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored JSON is unreadable", e);
        }
    }
}
