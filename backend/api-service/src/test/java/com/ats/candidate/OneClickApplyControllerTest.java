package com.ats.candidate;

import java.time.Instant;
import java.util.UUID;

import com.ats.auth.RefreshTokenRepository;
import com.ats.auth.Role;
import com.ats.auth.SecurityConfig;
import com.ats.auth.TokenService;
import com.ats.auth.UserAccount;
import com.ats.auth.UserAccountRepository;
import com.ats.candidate.MyApplicationsController.CandidateFacingStatus;
import com.ats.candidate.MyApplicationsController.MyApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** POST /api/candidate/jobs/{jobId}/apply through the real security filter chain. */
@WebMvcTest(controllers = OneClickApplyController.class,
        properties = {"app.auth.jwt-secret=test-secret-that-is-at-least-32-bytes-long",
                "app.auth.access-token-ttl=15m", "app.auth.refresh-token-ttl=7d"})
@Import({SecurityConfig.class, TokenService.class})
class OneClickApplyControllerTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TokenService tokens;

    @MockitoBean
    private OneClickApplyService oneClick;
    @MockitoBean
    private UserAccountRepository users;
    @MockitoBean
    private RefreshTokenRepository refreshTokens;

    private final UserAccount sanjay = new UserAccount("sanjay@test.dev", "hash", Role.CANDIDATE);
    private final UserAccount recruiter = new UserAccount("recruiter@ats.local", "hash", Role.RECRUITER);
    private final UUID fullStack = UUID.fromString("00000000-0000-0000-0000-000000000102");

    private String bearer(UserAccount user) {
        return "Bearer " + tokens.issue(user).accessToken();
    }

    @Test
    void oneClickCreatesAnApplicationForTheCallersOwnAccount() throws Exception {
        UUID applicationId = UUID.randomUUID();
        when(oneClick.apply(sanjay.getId(), fullStack)).thenReturn(new MyApplication(applicationId,
                "Full-Stack Engineer (Node)", CandidateFacingStatus.RECEIVED, Instant.parse("2026-12-04T10:00:00Z")));

        mvc.perform(post("/api/candidate/jobs/" + fullStack + "/apply").header("Authorization", bearer(sanjay)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.applicationId").value(applicationId.toString()))
                .andExpect(jsonPath("$.jobTitle").value("Full-Stack Engineer (Node)"))
                .andExpect(jsonPath("$.status").value("RECEIVED"));
    }

    @Test
    void applyingTwiceAnswers409() throws Exception {
        when(oneClick.apply(sanjay.getId(), fullStack))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "you already applied to this job"));

        mvc.perform(post("/api/candidate/jobs/" + fullStack + "/apply").header("Authorization", bearer(sanjay)))
                .andExpect(status().isConflict());
    }

    @Test
    void recruitersAndAnonymousCallersCannotApply() throws Exception {
        mvc.perform(post("/api/candidate/jobs/" + fullStack + "/apply").header("Authorization", bearer(recruiter)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/candidate/jobs/" + fullStack + "/apply")).andExpect(status().isUnauthorized());
        verifyNoInteractions(oneClick);
    }
}
