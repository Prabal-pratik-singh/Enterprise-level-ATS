package com.ats.candidate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.ats.api.ApplicationService;
import com.ats.api.ResumeService;
import com.ats.api.UploadedFiles;
import com.ats.auth.Role;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** One-click apply with stand-in repositories: what it checks, and which Part 1 steps it reuses. */
class OneClickApplyServiceTest {

    private final UserAccountRepository users = mock(UserAccountRepository.class);
    private final JobRepository jobs = mock(JobRepository.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final MasterProfileRepository profiles = mock(MasterProfileRepository.class);
    private final ProfileResumeRepository profileResumes = mock(ProfileResumeRepository.class);
    private final CandidateRepository candidates = mock(CandidateRepository.class);
    private final ApplicationService applicationService = mock(ApplicationService.class);
    private final ResumeService resumeService = mock(ResumeService.class);
    private final UploadedFiles files = mock(UploadedFiles.class);
    private final OneClickApplyService service = new OneClickApplyService(users, jobs, applications, profiles,
            profileResumes, candidates, applicationService, resumeService, files, new ObjectMapper());

    private final UserAccount sanjay = new UserAccount("sanjay@test.dev", "hash", Role.CANDIDATE);
    private final Job fullStack = new Job("Full-Stack Engineer (Node)", null, "{}", "Remote");
    private final ProfileResume resumeV1 = new ProfileResume(sanjay.getId(), 1,
            "profiles/" + sanjay.getId() + "/v1/resume.pdf", "application/pdf", 1234L, "abc123");
    private final MasterProfile profile = new MasterProfile(sanjay.getId());
    private final Candidate sanjaysRow = new Candidate("Sanjay Joshi", "sanjay@test.dev", null);

    @BeforeEach
    void aVerifiedCandidateWhoseResumeWasRead() {
        sanjay.markEmailVerified();
        profile.replaceExtracted(resumeV1.getId(), """
                {"contact":{"name":"Sanjay Joshi","email":"sanjay.j@example.com","phone":"+91 98765 43210"},
                 "skills":["java","node.js"]}""", 1.0);
        when(users.lockById(sanjay.getId())).thenReturn(Optional.of(sanjay));
        when(jobs.findById(fullStack.getId())).thenReturn(Optional.of(fullStack));
        when(applications.findAllOwnedBy(sanjay.getId())).thenReturn(List.of());
        when(profiles.findById(sanjay.getId())).thenReturn(Optional.of(profile));
        when(profileResumes.findById(resumeV1.getId())).thenReturn(Optional.of(resumeV1));
        when(candidates.findFirstByUserIdOrderByCreatedAtAsc(sanjay.getId())).thenReturn(Optional.of(sanjaysRow));
        when(applicationService.create(eq(fullStack.getId()), any(UUID.class)))
                .thenAnswer(call -> new Application(call.getArgument(0), call.getArgument(1)));
    }

    @Test
    void oneClickCopiesTheProfileResumeIntoANewApplication() {
        MyApplication result = service.apply(sanjay.getId(), fullStack.getId());

        String key = "resumes/" + fullStack.getId() + "/" + result.applicationId() + "/v1/resume.pdf";
        InOrder order = inOrder(users, applicationService, files, resumeService);
        order.verify(users).lockById(sanjay.getId());                                   // the lock comes first
        order.verify(applicationService).create(fullStack.getId(), sanjaysRow.getId());  // his row, reused
        order.verify(files).copy(resumeV1.getS3Key(), key);
        order.verify(resumeService).complete(result.applicationId(), key);              // → resume.uploaded
        assertThat(result.jobTitle()).isEqualTo("Full-Stack Engineer (Node)");
        assertThat(result.status()).isEqualTo(CandidateFacingStatus.RECEIVED);
        verify(candidates, never()).saveAndFlush(any());
    }

    @Test
    void theFirstApplyGivesTheAccountACandidateRowOfItsOwn() {
        when(candidates.findFirstByUserIdOrderByCreatedAtAsc(sanjay.getId())).thenReturn(Optional.empty());
        when(candidates.saveAndFlush(any(Candidate.class))).thenAnswer(call -> call.getArgument(0));

        service.apply(sanjay.getId(), fullStack.getId());

        ArgumentCaptor<Candidate> saved = ArgumentCaptor.forClass(Candidate.class);
        verify(candidates).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getFullName()).isEqualTo("Sanjay Joshi");   // as the resume says
        assertThat(saved.getValue().getEmail()).isEqualTo("sanjay@test.dev");   // the verified address, not the file's
        assertThat(saved.getValue().getPhone()).isEqualTo("+91 98765 43210");
        verify(candidates).linkToAccount(saved.getValue().getId(), sanjay.getId());
        verify(applicationService).create(fullStack.getId(), saved.getValue().getId());
    }

    @Test
    void applyingTwiceToTheSameJobIs409() {
        when(applications.findAllOwnedBy(sanjay.getId()))
                .thenReturn(List.of(new Application(fullStack.getId(), sanjaysRow.getId())));

        assertStatus(() -> service.apply(sanjay.getId(), fullStack.getId()), HttpStatus.CONFLICT,
                "you already applied to this job");
        verifyNoInteractions(applicationService, files, resumeService);
    }

    @Test
    void aClosedOrUnknownJobIs404() {
        ReflectionTestUtils.setField(fullStack, "status", "CLOSED");

        assertStatus(() -> service.apply(sanjay.getId(), fullStack.getId()), HttpStatus.NOT_FOUND, "no open job with this id");
        assertStatus(() -> service.apply(sanjay.getId(), UUID.randomUUID()), HttpStatus.NOT_FOUND, "no open job with this id");
        verifyNoInteractions(applicationService, files, resumeService);
    }

    @Test
    void anUnverifiedEmailIs403() {
        UserAccount unverified = new UserAccount("new@test.dev", "hash", Role.CANDIDATE);
        when(users.lockById(unverified.getId())).thenReturn(Optional.of(unverified));

        assertStatus(() -> service.apply(unverified.getId(), fullStack.getId()), HttpStatus.FORBIDDEN,
                "verify your e-mail first — your application is sent with it");
        verifyNoInteractions(applicationService, files, resumeService);
    }

    @Test
    void withoutAResumeThatWasReadItIs409() {
        when(profiles.findById(sanjay.getId())).thenReturn(Optional.empty());   // nothing uploaded yet
        assertStatus(() -> service.apply(sanjay.getId(), fullStack.getId()), HttpStatus.CONFLICT, "upload your resume first");

        when(profiles.findById(sanjay.getId())).thenReturn(Optional.of(new MasterProfile(sanjay.getId())));   // not read yet
        assertStatus(() -> service.apply(sanjay.getId(), fullStack.getId()), HttpStatus.CONFLICT, "upload your resume first");
        verifyNoInteractions(applicationService, files, resumeService);
    }

    @Test
    void aMissingResumeFileIs409() {
        doThrow(NoSuchKeyException.builder().message("gone").build()).when(files).copy(anyString(), anyString());

        assertStatus(() -> service.apply(sanjay.getId(), fullStack.getId()), HttpStatus.CONFLICT,
                "your resume file is missing — upload it again");
        verifyNoInteractions(resumeService);   // the transaction rolls the new application back
    }

    @Test
    void springCanBuildIt() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(UserAccountRepository.class, () -> users);
            context.registerBean(JobRepository.class, () -> jobs);
            context.registerBean(ApplicationRepository.class, () -> applications);
            context.registerBean(MasterProfileRepository.class, () -> profiles);
            context.registerBean(ProfileResumeRepository.class, () -> profileResumes);
            context.registerBean(CandidateRepository.class, () -> candidates);
            context.registerBean(ApplicationService.class, () -> applicationService);
            context.registerBean(ResumeService.class, () -> resumeService);
            context.registerBean(UploadedFiles.class, () -> files);
            context.registerBean(ObjectMapper.class);
            context.register(OneClickApplyService.class);
            context.refresh();

            assertThat(context.getBean(OneClickApplyService.class)).isNotNull();
        }
    }

    private static void assertStatus(ThrowingCallable call, HttpStatus status, String reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class, e -> {
            assertThat(e.getStatusCode()).isEqualTo(status);
            assertThat(e.getReason()).isEqualTo(reason);
        });
    }
}
