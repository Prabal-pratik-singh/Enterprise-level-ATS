package com.ats.candidate;

import java.util.List;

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

/** GET /api/candidate/profile/roles through the real security filter chain: the caller's own roles only. */
@WebMvcTest(controllers = RoleFitsController.class,
        properties = {"app.auth.jwt-secret=test-secret-that-is-at-least-32-bytes-long",
                "app.auth.access-token-ttl=15m", "app.auth.refresh-token-ttl=7d"})
@Import({SecurityConfig.class, TokenService.class})
class RoleFitsControllerTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TokenService tokens;

    @MockitoBean
    private RoleFits roleFits;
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
    void aCandidateGetsTheirOwnTopRoles() throws Exception {
        when(roleFits.ofProfile(sanjay.getId())).thenReturn(List.of(new RoleFits.RoleFitView("backend", "Backend Engineer",
                0.71, new ObjectMapper().readTree("{\"matchedCore\":[\"java\"],\"missingCore\":[\"microservices\"]}"))));

        mvc.perform(get("/api/candidate/profile/roles").header("Authorization", bearer(sanjay)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].role").value("Backend Engineer"))
                .andExpect(jsonPath("$[0].fit").value(0.71))
                .andExpect(jsonPath("$[0].evidence.matchedCore[0]").value("java"))
                .andExpect(jsonPath("$[0].evidence.missingCore[0]").value("microservices"));
    }

    @Test
    void recruitersAndAnonymousCallersCannotUseIt() throws Exception {
        mvc.perform(get("/api/candidate/profile/roles").header("Authorization", bearer(recruiter)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/candidate/profile/roles")).andExpect(status().isUnauthorized());
        verifyNoInteractions(roleFits);
    }
}
