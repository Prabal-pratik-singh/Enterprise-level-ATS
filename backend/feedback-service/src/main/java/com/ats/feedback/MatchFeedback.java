package com.ats.feedback;

import java.time.YearMonth;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.ats.domain.Job;
import com.ats.domain.JobRepository;
import com.ats.scoring.JobRequirements;
import com.ats.scoring.ScoreCard;
import com.ats.scoring.ScoringEngine;
import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

/**
 * Part 1 of a report: the profile scored against every OPEN job with the Part 1 scoring engine (the same
 * number the job board and the recruiter show), best first — with missing must-haves and weak areas.
 */
@Component
public class MatchFeedback {

    /** weakAreas: the engine's parts below 50 % for this job, in plain words. */
    public record Match(UUID jobId, String title, double score, List<String> missingMustHaves, List<String> weakAreas) {
    }

    private static final Map<String, String> AREAS = Map.of(
            "skill_match", "skills", "experience_fit", "experience", "project_relevance", "project relevance",
            "education", "education", "certifications", "certifications", "resume_quality", "resume completeness");

    private final JobRepository jobs;
    private final ScoringEngine engine;
    private final SkillTaxonomy taxonomy;
    private final ObjectMapper mapper;
    private final FeedbackProperties props;

    public MatchFeedback(JobRepository jobs, ScoringEngine engine, SkillTaxonomy taxonomy, ObjectMapper mapper,
                         FeedbackProperties props) {
        this.jobs = jobs;
        this.engine = engine;
        this.taxonomy = taxonomy;
        this.mapper = mapper;
        this.props = props;
    }

    public List<Match> top(JsonNode profile, YearMonth now) {
        Set<String> skills = new HashSet<>();
        profile.path("skills").forEach(skill -> skills.add(skill.asText("").toLowerCase(Locale.ROOT)));
        return jobs.findAll().stream()
                .filter(Job::isOpen)
                .map(job -> {
                    JobRequirements requirements = JobRequirements.parse(read(job.getRequirements()), taxonomy);
                    ScoreCard card = engine.score(profile, requirements, now);
                    List<String> missing = requirements.mustHave().stream().filter(skill -> !skills.contains(skill)).toList();
                    List<String> weak = card.components().entrySet().stream()
                            .filter(part -> part.getValue() < 0.5)
                            .map(part -> AREAS.getOrDefault(part.getKey(), part.getKey()))
                            .toList();
                    return new Match(job.getId(), job.getTitle(), card.finalScore(), missing, weak);
                })
                .sorted(Comparator.comparingDouble(Match::score).reversed().thenComparing(Match::title))
                .limit(props.topMatches())
                .toList();
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored job requirements are unreadable", e);
        }
    }
}
