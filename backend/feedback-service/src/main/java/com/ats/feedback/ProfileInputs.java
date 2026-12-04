package com.ats.feedback;

import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.ats.config.S3Properties;
import com.ats.profile.EffectiveProfile;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

/**
 * Everything a report is made from, for one account: the profile as read from the current resume version,
 * the same with the candidate's own fixes (effective), the file's text (parsed.json next to it in MinIO)
 * and the profile's top roles from the classifier.
 */
@Component
public class ProfileInputs {

    public record Inputs(UUID userId, int version, JsonNode extracted, JsonNode effective, String resumeText,
                         List<RoleFact> roles) {
    }

    private static final Logger log = LoggerFactory.getLogger(ProfileInputs.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final EffectiveProfile effectiveProfile;
    private final S3Client s3;
    private final S3Properties s3Props;

    public ProfileInputs(JdbcTemplate jdbc, ObjectMapper mapper, EffectiveProfile effectiveProfile, S3Client s3,
                         S3Properties s3Props) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.effectiveProfile = effectiveProfile;
        this.s3 = s3;
        this.s3Props = s3Props;
    }

    public Optional<Inputs> load(UUID userId, YearMonth now) {
        return jdbc.query("""
                        select mp.profile::text, mp.profile_overrides::text, pr.version, pr.parsed_s3_key
                          from candidate_master_profiles mp join profile_resumes pr on pr.id = mp.current_resume_id
                         where mp.user_id = ? and mp.profile is not null""",
                (rs, row) -> {
                    JsonNode extracted = read(rs.getString(1));
                    JsonNode effective = effectiveProfile.apply(extracted, read(rs.getString(2)), now);
                    return new Inputs(userId, rs.getInt(3), extracted, effective, resumeText(rs.getString(4)), roles(userId));
                }, userId).stream().findFirst();
    }

    private List<RoleFact> roles(UUID userId) {
        return jdbc.query("""
                        select f.role_id, r.name, f.fit from role_fits f join role_archetypes r on r.id = f.role_id
                         where f.subject_type = 'PROFILE' and f.subject_id = ? order by f.fit desc, f.role_id""",
                (rs, row) -> new RoleFact(rs.getString(1), rs.getString(2), (int) Math.round(rs.getDouble(3) * 100)), userId);
    }

    /** The resume's text as the parser wrote it; empty if it cannot be read (the text-based checks then fail softly). */
    private String resumeText(String parsedKey) {
        if (parsedKey == null) {
            return "";
        }
        try {
            byte[] json = s3.getObjectAsBytes(GetObjectRequest.builder().bucket(s3Props.bucket()).key(parsedKey).build())
                    .asByteArray();
            return mapper.readTree(json).path("text").asText("");
        } catch (Exception e) {
            log.warn("could not read {}: {}", parsedKey, e.getMessage());
            return "";
        }
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("stored profile JSON is unreadable", e);
        }
    }
}
