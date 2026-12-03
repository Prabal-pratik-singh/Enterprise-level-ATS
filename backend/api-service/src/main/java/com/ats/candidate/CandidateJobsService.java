package com.ats.candidate;

import java.time.YearMonth;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.ats.domain.Application;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.Job;
import com.ats.domain.JobRepository;
import com.ats.scoring.JobRequirements;
import com.ats.scoring.ScoreCard;
import com.ats.scoring.ScoringEngine;
import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * The candidate's job board (C5): every OPEN job, scored against the candidate's effective profile with
 * the same ScoringEngine the matcher uses for recruiters — so the match % here is the number a recruiter
 * would see (before fraud and AI-rerank adjustments). With a few dozen jobs, scoring them all per request
 * takes milliseconds; caching and a vector pre-filter only pay off at thousands of jobs.
 */
@Service
public class CandidateJobsService {

    /** matchPercent / eligibility are null while the candidate has no profile read yet. */
    public record JobView(UUID jobId, String title, String description, String location, Double matchPercent,
                          Eligibility eligibility, List<String> why, boolean applied) {
    }

    private final JobRepository jobs;
    private final ApplicationRepository applications;
    private final ProfileViews profiles;
    private final ScoringEngine engine;
    private final SkillTaxonomy taxonomy;
    private final ObjectMapper mapper;

    public CandidateJobsService(JobRepository jobs, ApplicationRepository applications, ProfileViews profiles,
                                ScoringEngine engine, SkillTaxonomy taxonomy, ObjectMapper mapper) {
        this.jobs = jobs;
        this.applications = applications;
        this.profiles = profiles;
        this.engine = engine;
        this.taxonomy = taxonomy;
        this.mapper = mapper;
    }

    public List<JobView> list(UUID userId, String q, String location, Double minMatch) {
        JsonNode profile = profiles.viewOf(userId).profile();   // effective: what was read + their fixes
        Set<UUID> appliedTo = new HashSet<>(applications.findAllOwnedBy(userId).stream()
                .map(Application::getJobId).toList());
        String query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);

        return jobs.findAll().stream()
                .filter(Job::isOpen)                                                       // closed jobs: never shown
                .filter(job -> query.isEmpty() || job.getTitle().toLowerCase(Locale.ROOT).contains(query))
                .filter(job -> location == null || location.isBlank() || location.equalsIgnoreCase(job.getLocation()))
                .map(job -> view(job, profile, appliedTo.contains(job.getId())))
                .filter(view -> minMatch == null || (view.matchPercent() != null && view.matchPercent() >= minMatch))
                .sorted(Comparator.comparing(JobView::matchPercent, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(JobView::title))
                .toList();
    }

    private JobView view(Job job, JsonNode profile, boolean applied) {
        if (profile == null) {
            return new JobView(job.getId(), job.getTitle(), job.getDescription(), job.getLocation(), null, null,
                    List.of("Upload your resume to see your match."), applied);
        }
        JobRequirements requirements = JobRequirements.parse(read(job.getRequirements()), taxonomy);
        ScoreCard card = engine.score(profile, requirements, YearMonth.now());
        Set<String> skills = new HashSet<>();
        profile.path("skills").forEach(skill -> skills.add(skill.asText("").toLowerCase(Locale.ROOT)));
        int months = profile.at("/derived/total_experience_months").asInt(0);
        return new JobView(job.getId(), job.getTitle(), job.getDescription(), job.getLocation(), card.finalScore(),
                Eligibility.of(requirements, skills, months, card.knockedOut()),
                card.evidence().stream().map(ScoreCard.Evidence::text).toList(), applied);
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored job requirements are unreadable", e);
        }
    }
}
