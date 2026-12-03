package com.ats.candidate;

import java.util.List;
import java.util.UUID;

import com.ats.auth.RefreshTokenRepository;
import com.ats.auth.Role;
import com.ats.auth.SecurityConfig;
import com.ats.auth.TokenService;
import com.ats.auth.UserAccount;
import com.ats.auth.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/candidate/jobs through the real security filter chain: candidates only, the account from the token. */
@WebMvcTest(controllers = CandidateJobsController.class,
        properties = {"app.auth.jwt-secret=test-secret-that-is-at-least-32-bytes-long",
                "app.auth.access-token-ttl=15m", "app.auth.refresh-token-ttl=7d"})
@Import({SecurityConfig.class, TokenService.class})
class CandidateJobsControllerTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TokenService tokens;

    @MockitoBean
    private CandidateJobsService jobs;
    @MockitoBean
    private UserAccountRepository users;
    @MockitoBean
    private RefreshTokenRepository refreshTokens;

    private final UserAccount sanjay = new UserAccount("sanjay@test.dev", "hash", Role.CANDIDATE);
    private final UserAccount recruiter = new UserAccount("recruiter@ats.local", "hash", Role.RECRUITER);

    private String bearer(UserAccount user) {
        return "Bearer " + tokens.issue(user).accessToken();
    }

    @Test
    void aCandidateGetsTheirOwnListWithEligibility() throws Exception {
        Eligibility partly = new Eligibility(Eligibility.Level.PARTLY, List.of("kubernetes"),
                new Eligibility.Experience(72, 36), "Missing kubernetes — each missing must-have lowers your score ceiling by 25%.");
        when(jobs.list(sanjay.getId(), "devops", "Remote", 40.0)).thenReturn(List.of(new CandidateJobsService.JobView(
                UUID.randomUUID(), "DevOps Engineer", null, "Remote", 46.46, partly,
                List.of("MISSING must-have: kubernetes"), false)));

        mvc.perform(get("/api/candidate/jobs").param("q", "devops").param("location", "Remote")
                        .param("minMatch", "40").header("Authorization", bearer(sanjay)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].title").value("DevOps Engineer"))
                .andExpect(jsonPath("$[0].matchPercent").value(46.46))
                .andExpect(jsonPath("$[0].eligibility.level").value("PARTLY"))
                .andExpect(jsonPath("$[0].eligibility.missingMustHaves[0]").value("kubernetes"))
                .andExpect(jsonPath("$[0].eligibility.experience.you").value(72))
                .andExpect(jsonPath("$[0].eligibility.experience.asked").value(36))
                .andExpect(jsonPath("$[0].why[0]").value("MISSING must-have: kubernetes"))
                .andExpect(jsonPath("$[0].applied").value(false));
    }

    @Test
    void recruitersAndAnonymousCallersCannotUseIt() throws Exception {
        mvc.perform(get("/api/candidate/jobs").header("Authorization", bearer(recruiter)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/candidate/jobs")).andExpect(status().isUnauthorized());
    }
}
