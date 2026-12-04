package com.ats.candidate;

import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** A candidate's top roles (C3) — written by the classifier service into role_fits, read here. */
@Component
public class RoleFits {

    /** evidence: {"matchedCore":[...],"matchedSupporting":[...],"missingCore":[...],"skillCoverage":..,"similarity":..,"skillsOnly":..} */
    public record RoleFitView(String roleId, String role, double fit, JsonNode evidence) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public RoleFits(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /** Best first; empty until the classifier has seen this account's read resume. */
    public List<RoleFitView> ofProfile(UUID userId) {
        return jdbc.query("""
                        select f.role_id, r.name, f.fit, f.evidence::text
                          from role_fits f join role_archetypes r on r.id = f.role_id
                         where f.subject_type = 'PROFILE' and f.subject_id = ?
                         order by f.fit desc, f.role_id""",
                (rs, row) -> new RoleFitView(rs.getString(1), rs.getString(2), rs.getDouble(3), read(rs.getString(4))),
                userId);
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored role evidence is unreadable", e);
        }
    }
}
