package com.ats.candidate;

import java.util.List;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** GET /api/candidate/profile/roles — the signed-in candidate's top 5 roles, with matched and missing skills. */
@RestController
@RequestMapping("/api/candidate/profile/roles")
public class RoleFitsController {

    private final RoleFits roleFits;

    public RoleFitsController(RoleFits roleFits) {
        this.roleFits = roleFits;
    }

    @GetMapping
    public List<RoleFits.RoleFitView> mine(@AuthenticationPrincipal Jwt token) {
        return roleFits.ofProfile(UUID.fromString(token.getSubject()));
    }
}
