package com.ats.candidate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.ats.candidate.MyApplicationsController.Step;
import com.ats.domain.Application;
import com.ats.domain.ApplicationEvent;
import com.ats.domain.ApplicationStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

/** The tracker shows candidate-safe steps only, each once, and always ends on the status the candidate sees. */
class ApplicationTimelineTest {

    private final Application app = new Application(UUID.randomUUID(), UUID.randomUUID());
    private final Instant applied = Instant.parse("2026-12-03T20:43:15Z");

    private ApplicationEvent at(String type, int secondsLater) {
        ApplicationEvent event = new ApplicationEvent(app.getId(), type, "{}");
        ReflectionTestUtils.setField(event, "createdAt", applied.plusSeconds(secondsLater));
        return event;
    }

    private List<String> steps(ApplicationEvent... history) {
        return MyApplicationsController.timelineOf(List.of(history), app).stream().map(Step::step).toList();
    }

    @Test
    void internalChecksNeverShow() {
        app.transitionTo(ApplicationStatus.SCORED);
        // Kabir Verma's real events from the batch 5a smoke test
        assertThat(steps(at("APPLIED", 0), at("RESUME_UPLOADED", 1), at("PARSED", 1), at("EXTRACTED", 6),
                at("TRUST_CHECKED", 6), at("DEDUPED", 6), at("SCORED", 6), at("EMBED_FAILED", 14), at("INDEX_FAILED", 14)))
                .containsExactly("Applied", "Resume received", "Resume read", "In review");
    }

    @Test
    void eachStepShowsOnceAtItsFirstTime() {
        app.transitionTo(ApplicationStatus.SCORED);

        List<Step> timeline = MyApplicationsController.timelineOf(
                List.of(at("APPLIED", 0), at("SCORED", 6), at("RERANKED", 60), at("SCORED", 90)), app);

        assertThat(timeline).extracting(Step::step).containsExactly("Applied", "In review");
        assertThat(timeline.get(1).at()).isEqualTo(applied.plusSeconds(6));   // not the re-score's time
    }

    @Test
    void aConfirmedFraudReadsLikeAnyOtherRejection() {
        app.transitionTo(ApplicationStatus.REJECTED);   // what a CONFIRM verdict does; its event is FRAUD_CONFIRMED

        List<Step> timeline = MyApplicationsController.timelineOf(
                List.of(at("APPLIED", 0), at("SCORED", 6), at("TRUST_CHECKED", 6), at("FRAUD_CONFIRMED", 300)), app);

        assertThat(timeline).extracting(Step::step).containsExactly("Applied", "In review", "Not selected");
        assertThat(timeline.toString()).doesNotContainIgnoringCase("fraud").doesNotContainIgnoringCase("trust");
    }

    @Test
    void aReversedRejectionDoesNotShowNotSelected() {
        app.transitionTo(ApplicationStatus.SHORTLISTED);   // rejected first, then shortlisted after all

        assertThat(steps(at("APPLIED", 0), at("SCORED", 6), at("REJECTED", 100), at("SHORTLISTED", 200)))
                .containsExactly("Applied", "In review");   // a shortlist stays internal too
    }

    @Test
    void anUnreadableResumeSaysSo() {
        app.transitionTo(ApplicationStatus.PARSE_FAILED);

        assertThat(steps(at("APPLIED", 0), at("RESUME_UPLOADED", 1), at("PARSE_FAILED", 2)))
                .containsExactly("Applied", "Resume received", "We couldn't read your resume");
    }

    @Test
    void aFlagBeforeAnyScoreStillReadsInReview() {
        app.transitionTo(ApplicationStatus.FLAGGED_FOR_REVIEW);

        assertThat(steps(at("APPLIED", 0), at("RESUME_UPLOADED", 1), at("PARSED", 1), at("TRUST_CHECKED", 6)))
                .containsExactly("Applied", "Resume received", "Resume read", "In review");
    }

    @Test
    void aFreshApplicationShowsOnlyWhatHappenedSoFar() {
        assertThat(steps(at("APPLIED", 0), at("RESUME_UPLOADED", 1))).containsExactly("Applied", "Resume received");
    }
}
