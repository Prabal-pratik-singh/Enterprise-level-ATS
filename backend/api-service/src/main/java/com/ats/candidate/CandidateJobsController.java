package com.ats.candidate;

import java.util.List;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/candidate/jobs?q=&location=&minMatch= — open jobs with match % and eligibility, best match first. */
@RestController
@RequestMapping("/api/candidate/jobs")
public class CandidateJobsController {

    private final CandidateJobsService jobs;

    public CandidateJobsController(CandidateJobsService jobs) {
        this.jobs = jobs;
    }

    @GetMapping
    public List<CandidateJobsService.JobView> list(@AuthenticationPrincipal Jwt token,
                                                    @RequestParam(required = false) String q,
                                                    @RequestParam(required = false) String location,
                                                    @RequestParam(required = false) Double minMatch) {
        return jobs.list(UUID.fromString(token.getSubject()), q, location, minMatch);
    }
}
