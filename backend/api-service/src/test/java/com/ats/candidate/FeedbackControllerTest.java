package com.ats.candidate;

import com.ats.auth.RefreshTokenRepository;
import com.ats.auth.Role;
import com.ats.auth.SecurityConfig;
import com.ats.auth.TokenService;
import com.ats.auth.UserAccount;
import com.ats.auth.UserAccountRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/candidate/feedback through the real security filter chain: the caller's own report only. */
@WebMvcTest(controllers = FeedbackController.class,
        properties = {"app.auth.jwt-secret=test-secret-that-is-at-least-32-bytes-long",
                "app.auth.access-token-ttl=15m", "app.auth.refresh-token-ttl=7d"})
@Import({SecurityConfig.class, TokenService.class})
class FeedbackControllerTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TokenService tokens;

    @MockitoBean
    private FeedbackController.Reports reports;
    @MockitoBean
    private UserAccountRepository users;
    @MockitoBean
    private RefreshTokenRepository refreshTokens;

    private final UserAccount sneha = new UserAccount("sneha@test.dev", "hash", Role.CANDIDATE);
    private final UserAccount recruiter = new UserAccount("recruiter@ats.local", "hash", Role.RECRUITER);

    private String bearer(UserAccount user) {
        return "Bearer " + tokens.issue(user).accessToken();
    }

    @Test
    void aCandidateGetsTheirOwnLatestReport() throws Exception {
        when(reports.latest(sneha.getId())).thenReturn(new FeedbackController.LatestFeedback(true, "2026-12-04T09:00:00Z",
                new ObjectMapper().readTree("{\"resumeVersion\":2,\"delta\":{\"positive\":true}}")));

        mvc.perform(get("/api/candidate/feedback").header("Authorization", bearer(sneha)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.report.resumeVersion").value(2))
                .andExpect(jsonPath("$.report.delta.positive").value(true));
    }

    @Test
    void recruitersAndAnonymousCallersCannotUseIt() throws Exception {
        mvc.perform(get("/api/candidate/feedback").header("Authorization", bearer(recruiter)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/candidate/feedback")).andExpect(status().isUnauthorized());
        verifyNoInteractions(reports);
    }
}
