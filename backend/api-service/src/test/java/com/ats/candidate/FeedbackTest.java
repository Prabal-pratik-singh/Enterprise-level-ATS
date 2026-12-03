package com.ats.candidate;

import java.util.Optional;

import com.ats.auth.RefreshTokenRepository;
import com.ats.auth.Role;
import com.ats.auth.SecurityConfig;
import com.ats.auth.TokenService;
import com.ats.auth.UserAccount;
import com.ats.auth.UserAccountRepository;
import com.ats.domain.Application;
import com.ats.domain.ApplicationEventRepository;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.ApplicationStatus;
import com.ats.domain.Candidate;
import com.ats.domain.CandidateRepository;
import com.ats.domain.Job;
import com.ats.domain.JobRepository;
import com.ats.domain.Score;
import com.ats.domain.ScoreRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * "Why not selected" (the brief's DoD): no breakdown unless the job shares feedback and the application was
 * not selected; a confirmed fraud gets the identical neutral answer; never anything from the fraud side.
 */
@WebMvcTest(controllers = MyApplicationsController.class,
        properties = {"app.auth.jwt-secret=test-secret-that-is-at-least-32-bytes-long",
                "app.auth.access-token-ttl=15m", "app.auth.refresh-token-ttl=7d"})
@Import({SecurityConfig.class, TokenService.class})
class FeedbackTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TokenService tokens;

    @MockitoBean
    private ApplicationRepository applications;
    @MockitoBean
    private CandidateRepository candidates;
    @MockitoBean
    private JobRepository jobs;
    @MockitoBean
    private ApplicationEventRepository events;
    @MockitoBean
    private ScoreRepository scores;
    @MockitoBean
    private UserAccountRepository users;
    @MockitoBean
    private RefreshTokenRepository refreshTokens;

    private final UserAccount sneha = new UserAccount("sneha@test.dev", "hash", Role.CANDIDATE);
    private final UserAccount ravi = new UserAccount("ravi@test.dev", "hash", Role.CANDIDATE);
    private final Job android = new Job("Android Developer", null, "{\"must_have\":[\"kotlin\",\"android\"]}", "Remote");
    private final Candidate row = new Candidate("Sneha Singh", "sneha@test.dev", null);
    private final Application app = new Application(android.getId(), row.getId());

    private String bearer(UserAccount user) {
        return "Bearer " + tokens.issue(user).accessToken();
    }

    private String feedbackUrl() {
        return "/api/candidate/applications/" + app.getId() + "/feedback";
    }

    @BeforeEach
    void snehasRejectedAndroidApplication() {
        ReflectionTestUtils.setField(row, "userId", sneha.getId());   // claimed by her account
        app.transitionTo(ApplicationStatus.REJECTED);
        Score score = new Score(app.getId());
        score.updateMatch(24.25,
                "{\"skill_match\":0.0,\"experience_fit\":1.0,\"project_relevance\":0.0,\"education\":1.0,"
                        + "\"certifications\":0.7,\"resume_quality\":1.0}",
                "[{\"type\":\"skill\",\"text\":\"MISSING must-have: kotlin\",\"positive\":false},"
                        + "{\"type\":\"skill\",\"text\":\"MISSING must-have: android\",\"positive\":false},"
                        + "{\"type\":\"experience\",\"text\":\"103 months vs 24 required\",\"positive\":true}]");
        score.updateTrust(0.9, 30.0, "[{\"code\":\"HIDDEN_TEXT\",\"weight\":30}]");   // must never leak
        when(applications.findById(app.getId())).thenReturn(Optional.of(app));
        when(candidates.findById(row.getId())).thenReturn(Optional.of(row));
        when(jobs.findById(android.getId())).thenReturn(Optional.of(android));
        when(scores.findByApplicationId(app.getId())).thenReturn(Optional.of(score));
    }

    private String body() throws Exception {
        return mvc.perform(get(feedbackUrl()).header("Authorization", bearer(sneha)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void withFeedbackOffThereIsNoBreakdown() throws Exception {
        mvc.perform(get(feedbackUrl()).header("Authorization", bearer(sneha)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.breakdown").isEmpty())
                .andExpect(jsonPath("$.missingMustHaves").isEmpty());
    }

    @Test
    void withFeedbackOnARejectionShowsTheMatchersBreakdown() throws Exception {
        android.shareFeedback(true);

        mvc.perform(get(feedbackUrl()).header("Authorization", bearer(sneha)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.breakdown.skill_match").value(0.0))
                .andExpect(jsonPath("$.breakdown.experience_fit").value(1.0))
                .andExpect(jsonPath("$.missingMustHaves[0]").value("kotlin"))
                .andExpect(jsonPath("$.missingMustHaves[1]").value("android"))
                .andExpect(jsonPath("$.reasons[2]").value("103 months vs 24 required"))
                .andExpect(content().string(not(containsString("HIDDEN_TEXT"))))
                .andExpect(content().string(not(containsString("penalty"))))
                .andExpect(content().string(not(containsString("fraud"))))
                .andExpect(content().string(not(containsString("rerank"))));
    }

    @Test
    void anApplicationStillInReviewGetsNothing() throws Exception {
        android.shareFeedback(true);
        app.transitionTo(ApplicationStatus.SCORED);

        assertThat(body()).contains("\"available\":false");
    }

    @Test
    void aConfirmedFraudGetsExactlyTheNeutralAnswer() throws Exception {
        String neutral = body();                    // feedback off
        android.shareFeedback(true);
        when(events.existsByApplicationIdAndEventType(app.getId(), "FRAUD_CONFIRMED")).thenReturn(true);

        assertThat(body()).isEqualTo(neutral);     // nothing hints that the reason is different
    }

    @Test
    void someoneElsesFeedbackIsForbidden() throws Exception {
        android.shareFeedback(true);
        mvc.perform(get(feedbackUrl()).header("Authorization", bearer(ravi)))
                .andExpect(status().isForbidden());
    }
}
