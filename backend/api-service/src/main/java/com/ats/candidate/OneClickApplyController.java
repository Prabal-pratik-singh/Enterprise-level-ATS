package com.ats.candidate;

import java.util.UUID;

import com.ats.candidate.MyApplicationsController.MyApplication;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/candidate/jobs/{jobId}/apply — one click: the profile resume becomes an application.
 * 201 with the new application; 403 e-mail not verified; 404 no such open job; 409 already applied or
 * no resume read yet.
 */
@RestController
public class OneClickApplyController {

    private final OneClickApplyService oneClick;

    public OneClickApplyController(OneClickApplyService oneClick) {
        this.oneClick = oneClick;
    }

    @PostMapping("/api/candidate/jobs/{jobId}/apply")
    @ResponseStatus(HttpStatus.CREATED)
    public MyApplication apply(@PathVariable UUID jobId, @AuthenticationPrincipal Jwt token) {
        return oneClick.apply(UUID.fromString(token.getSubject()), jobId);
    }
}
