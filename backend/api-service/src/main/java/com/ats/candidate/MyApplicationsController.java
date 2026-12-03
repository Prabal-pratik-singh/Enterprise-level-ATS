package com.ats.candidate;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.ats.domain.Application;
import com.ats.domain.ApplicationEvent;
import com.ats.domain.ApplicationEventRepository;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.ApplicationStatus;
import com.ats.domain.Candidate;
import com.ats.domain.CandidateRepository;
import com.ats.domain.Job;
import com.ats.domain.JobRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * A candidate's own applications — the ones their verified e-mail claimed. The caller's identity
 * always comes from the signed token (never from the URL), and every single-item read checks
 * ownership: asking for someone else's application id answers 403. Statuses are candidate-facing.
 */
@RestController
@RequestMapping("/api/candidate/applications")
public class MyApplicationsController {

    public record MyApplication(UUID applicationId, String jobTitle, CandidateFacingStatus status, Instant appliedAt) {
    }

    /** One line of the tracker: {"step": "Resume read", "at": "2026-12-04T..."}. */
    public record Step(String step, Instant at) {
    }

    /**
     * The pipeline events a candidate may see, as tracker steps. Everything else — fraud and duplicate
     * checks, the AI rerank, a shortlist — stays internal: no tip-offs.
     */
    private static final Map<String, String> VISIBLE_STEPS = Map.of(
            "APPLIED", "Applied",
            "RESUME_UPLOADED", "Resume received",
            "PARSED", "Resume read",
            "PARSE_FAILED", "We couldn't read your resume",
            "SCORED", "In review");

    /**
     * What a candidate may see. The pipeline's own states stay internal: a fraud flag reads exactly like
     * any other review (telling someone "you were flagged" teaches them to hide better), and a rejection
     * is a neutral "not selected" — reasons are shared only when a job opts in (Part 2, C5).
     */
    public enum CandidateFacingStatus {
        RECEIVED, IN_REVIEW, NOT_SELECTED, RESUME_UNREADABLE
    }

    /** No "default" branch on purpose: a new pipeline status will not compile until someone decides this. */
    static CandidateFacingStatus forCandidate(ApplicationStatus status) {
        return switch (status) {
            case APPLIED, PARSED, EXTRACTED -> CandidateFacingStatus.RECEIVED;
            case SCORED, FLAGGED_FOR_REVIEW, SHORTLISTED -> CandidateFacingStatus.IN_REVIEW;
            case REJECTED -> CandidateFacingStatus.NOT_SELECTED;
            case PARSE_FAILED -> CandidateFacingStatus.RESUME_UNREADABLE;
        };
    }

    private final ApplicationRepository applications;
    private final CandidateRepository candidates;
    private final JobRepository jobs;
    private final ApplicationEventRepository events;

    public MyApplicationsController(ApplicationRepository applications, CandidateRepository candidates,
                                    JobRepository jobs, ApplicationEventRepository events) {
        this.applications = applications;
        this.candidates = candidates;
        this.jobs = jobs;
        this.events = events;
    }

    @GetMapping
    public List<MyApplication> mine(@AuthenticationPrincipal Jwt token) {
        List<Application> mine = applications.findAllOwnedBy(callerId(token));
        Map<UUID, String> titles = jobs.findAllById(mine.stream().map(Application::getJobId).distinct().toList())
                .stream().collect(Collectors.toMap(Job::getId, Job::getTitle));
        return mine.stream().map(app -> view(app, titles::get)).toList();
    }

    @GetMapping("/{applicationId}")
    public MyApplication one(@PathVariable UUID applicationId, @AuthenticationPrincipal Jwt token) {
        Application app = ownedByCaller(applicationId, token);
        return view(app, jobId -> jobs.findById(jobId).map(Job::getTitle).orElse(null));
    }

    /** The tracker: what happened to this application so far, oldest first, in candidate-facing words. */
    @GetMapping("/{applicationId}/timeline")
    public List<Step> timeline(@PathVariable UUID applicationId, @AuthenticationPrincipal Jwt token) {
        Application app = ownedByCaller(applicationId, token);
        return timelineOf(events.findByApplicationIdOrderByCreatedAtAsc(app.getId()), app);
    }

    /**
     * Each visible step once, at its first time (a re-score does not repeat "In review"). The last step
     * always matches the status the candidate sees: a fraud verdict or a reversed decision changes the
     * status without a visible event, so the outcome comes from the status, never from those events.
     */
    static List<Step> timelineOf(List<ApplicationEvent> history, Application app) {
        Map<String, Instant> steps = new LinkedHashMap<>();
        for (ApplicationEvent event : history) {
            String step = VISIBLE_STEPS.get(event.getEventType());
            if (step != null) {
                steps.putIfAbsent(step, event.getCreatedAt());
            }
        }
        String outcome = switch (forCandidate(app.getStatus())) {   // no default: a new status must decide
            case RECEIVED -> null;   // still on its way: the steps so far say how far it got
            case IN_REVIEW -> "In review";
            case NOT_SELECTED -> "Not selected";
            case RESUME_UNREADABLE -> "We couldn't read your resume";
        };
        if (outcome != null) {
            steps.putIfAbsent(outcome, app.getUpdatedAt());   // updatedAt = when the status last changed
        }
        return steps.entrySet().stream().map(step -> new Step(step.getKey(), step.getValue())).toList();
    }

    /** 404 when it does not exist; 403 when it is unclaimed (null owner) or someone else's. */
    private Application ownedByCaller(UUID applicationId, Jwt token) {
        Application app = applications.findById(applicationId).orElseThrow(MyApplicationsController::notFound);
        Candidate owner = candidates.findById(app.getCandidateId()).orElseThrow(MyApplicationsController::notFound);
        if (!callerId(token).equals(owner.getUserId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "not your application");
        }
        return app;
    }

    private static MyApplication view(Application app, Function<UUID, String> titleOf) {
        return new MyApplication(app.getId(), titleOf.apply(app.getJobId()), forCandidate(app.getStatus()),
                app.getCreatedAt());
    }

    private static UUID callerId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "no such application");
    }
}
