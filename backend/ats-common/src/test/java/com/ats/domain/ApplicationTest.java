package com.ats.domain;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Pipeline steps move an application along; only a person can undo a person's decision. */
class ApplicationTest {

    private final Application app = new Application(UUID.randomUUID(), UUID.randomUUID());

    @Test
    void pipelineStepsMoveAnUndecidedApplication() {
        assertThat(app.advanceTo(ApplicationStatus.PARSED)).isTrue();
        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.PARSED);

        app.transitionTo(ApplicationStatus.FLAGGED_FOR_REVIEW);   // a flag is not a decision: a new resume re-checks it
        assertThat(app.advanceTo(ApplicationStatus.PARSED)).isTrue();

        app.transitionTo(ApplicationStatus.PARSE_FAILED);          // a new upload may still be readable
        assertThat(app.advanceTo(ApplicationStatus.PARSED)).isTrue();
    }

    @Test
    void aHumanDecisionIsNeverOverwrittenByAPipelineStep() {
        for (ApplicationStatus decision : new ApplicationStatus[] {ApplicationStatus.SHORTLISTED, ApplicationStatus.REJECTED}) {
            app.transitionTo(decision);
            Instant decidedAt = app.getUpdatedAt();

            for (ApplicationStatus step : new ApplicationStatus[] {ApplicationStatus.PARSED, ApplicationStatus.PARSE_FAILED,
                    ApplicationStatus.EXTRACTED, ApplicationStatus.SCORED}) {
                assertThat(app.advanceTo(step)).isFalse();
            }
            assertThat(app.getStatus()).isEqualTo(decision);
            assertThat(app.getUpdatedAt()).isEqualTo(decidedAt);   // the tracker's "Not selected" keeps its time
        }
    }

    @Test
    void aPersonCanStillChangeTheirMind() {
        app.transitionTo(ApplicationStatus.REJECTED);

        app.transitionTo(ApplicationStatus.SHORTLISTED);   // the recruiter's own path

        assertThat(app.getStatus()).isEqualTo(ApplicationStatus.SHORTLISTED);
        assertThat(app.isDecidedByHuman()).isTrue();
    }
}
