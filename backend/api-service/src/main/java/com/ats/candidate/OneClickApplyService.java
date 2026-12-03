package com.ats.candidate;

import java.util.UUID;

import com.ats.api.ApplicationService;
import com.ats.api.ResumeService;
import com.ats.api.UploadedFiles;
import com.ats.auth.UserAccount;
import com.ats.auth.UserAccountRepository;
import com.ats.candidate.MyApplicationsController.CandidateFacingStatus;
import com.ats.candidate.MyApplicationsController.MyApplication;
import com.ats.domain.Application;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.Candidate;
import com.ats.domain.CandidateRepository;
import com.ats.domain.Job;
import com.ats.domain.JobRepository;
import com.ats.domain.MasterProfile;
import com.ats.domain.MasterProfileRepository;
import com.ats.domain.ProfileResume;
import com.ats.domain.ProfileResumeRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

/**
 * One-click apply (C5): the candidate's profile resume becomes a normal Part 1 application. MinIO copies
 * the file to the application's own key, then the same code as a form application runs — the application
 * row with its APPLIED event, the file checks and resume.uploaded — so the pipeline cannot tell the
 * difference. Recruiters score the resume FILE: the candidate's own profile fixes are not sent (a skill
 * someone typed in must not look like one read from their resume; flagged self-reported skills are C6).
 */
@Service
public class OneClickApplyService {

    private final UserAccountRepository users;
    private final JobRepository jobs;
    private final ApplicationRepository applications;
    private final MasterProfileRepository profiles;
    private final ProfileResumeRepository profileResumes;
    private final CandidateRepository candidates;
    private final ApplicationService applicationService;
    private final ResumeService resumeService;
    private final UploadedFiles files;
    private final ObjectMapper mapper;

    public OneClickApplyService(UserAccountRepository users, JobRepository jobs, ApplicationRepository applications,
                                MasterProfileRepository profiles, ProfileResumeRepository profileResumes,
                                CandidateRepository candidates, ApplicationService applicationService,
                                ResumeService resumeService, UploadedFiles files, ObjectMapper mapper) {
        this.users = users;
        this.jobs = jobs;
        this.applications = applications;
        this.profiles = profiles;
        this.profileResumes = profileResumes;
        this.candidates = candidates;
        this.applicationService = applicationService;
        this.resumeService = resumeService;
        this.files = files;
        this.mapper = mapper;
    }

    @Transactional
    public MyApplication apply(UUID userId, UUID jobId) {
        // the account's row stays locked until this commits: a double click waits here, then gets the 409 below
        UserAccount me = users.lockById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "unknown account"));
        if (!me.isEmailVerified()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "verify your e-mail first — your application is sent with it");
        }
        Job job = jobs.findById(jobId).filter(Job::isOpen)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no open job with this id"));
        if (applications.findAllOwnedBy(userId).stream().anyMatch(app -> app.getJobId().equals(jobId))) {
            // applications sent through the public form, and claimed later by e-mail, count too
            throw new ResponseStatusException(HttpStatus.CONFLICT, "you already applied to this job");
        }
        MasterProfile profile = profiles.findById(userId)
                .filter(p -> p.getCurrentResumeId() != null && p.getProfile() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "upload your resume first"));
        ProfileResume resume = profileResumes.findById(profile.getCurrentResumeId())   // the one the profile shows
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "upload your resume first"));

        Candidate candidate = candidates.findFirstByUserIdOrderByCreatedAtAsc(userId)
                .orElseGet(() -> newCandidateRow(me, profile));
        Application app = applicationService.create(jobId, candidate.getId());   // APPLIED + application.created
        String key = "resumes/%s/%s/v1/resume.%s".formatted(jobId, app.getId(),
                UploadedFiles.extensionOf(resume.getS3Key()));
        try {
            files.copy(resume.getS3Key(), key);
        } catch (NoSuchKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "your resume file is missing — upload it again");
        }
        resumeService.complete(app.getId(), key);   // the file checks, RESUME_UPLOADED and resume.uploaded
        return new MyApplication(app.getId(), job.getTitle(), CandidateFacingStatus.RECEIVED, app.getCreatedAt());
    }

    /** The account's first application: a candidate row of its own, named as the resume says. */
    private Candidate newCandidateRow(UserAccount me, MasterProfile profile) {
        JsonNode contact = read(profile.getProfile()).path("contact");
        String name = contact.path("name").asText("").trim();
        String phone = contact.path("phone").asText("").trim();
        Candidate row = candidates.saveAndFlush(new Candidate(
                name.isEmpty() ? me.getEmail().substring(0, me.getEmail().indexOf('@')) : name,
                me.getEmail(),                       // the verified address, not one read from the file
                phone.isEmpty() ? null : phone));
        candidates.linkToAccount(row.getId(), me.getId());
        return row;
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored profile JSON is unreadable", e);
        }
    }
}
