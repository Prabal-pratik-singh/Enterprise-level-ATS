package com.ats.candidate;

import java.util.Optional;
import java.util.UUID;

import com.ats.candidate.MyApplicationEventsListener.ApplicationUpdate;
import com.ats.candidate.MyApplicationsController.CandidateFacingStatus;
import com.ats.domain.Application;
import com.ats.domain.ApplicationRepository;
import com.ats.domain.ApplicationStatus;
import com.ats.domain.Candidate;
import com.ats.domain.CandidateRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Live tracker pushes reach the application's owner, with the candidate-facing status only. */
class MyApplicationEventsListenerTest {

    private final ProfileSseHub hub = mock(ProfileSseHub.class);
    private final ApplicationRepository applications = mock(ApplicationRepository.class);
    private final CandidateRepository candidates = mock(CandidateRepository.class);
    private final MyApplicationEventsListener listener =
            new MyApplicationEventsListener(new ObjectMapper(), hub, applications, candidates);

    private final UUID ravi = UUID.randomUUID();
    private final Candidate ravisRow = new Candidate("Ravi Kumar", "ravi@test.dev", null);
    private final Application app = new Application(UUID.randomUUID(), ravisRow.getId());

    private String event(String type) {
        return "{\"event_id\":\"" + UUID.randomUUID() + "\",\"event_type\":\"" + type + "\",\"application_id\":\""
                + app.getId() + "\",\"job_id\":\"" + app.getJobId() + "\"}";
    }

    @BeforeEach
    void raviHasHisPageOpen() {
        ReflectionTestUtils.setField(ravisRow, "userId", ravi);   // claimed by his account
        when(hub.anyoneWatching()).thenReturn(true);
        when(hub.watched(ravi)).thenReturn(true);
        when(applications.findById(app.getId())).thenReturn(Optional.of(app));
        when(candidates.findById(ravisRow.getId())).thenReturn(Optional.of(ravisRow));
    }

    @Test
    void aScoredApplicationIsPushedToItsOwner() {
        app.transitionTo(ApplicationStatus.SCORED);

        listener.onApplicationEvent(event("application.scored"));

        verify(hub).push(ravi, "application", new ApplicationUpdate(app.getId(), CandidateFacingStatus.IN_REVIEW));
    }

    @Test
    void aFraudFlagIsPushedAsInReview() {
        app.transitionTo(ApplicationStatus.FLAGGED_FOR_REVIEW);

        listener.onApplicationEvent(event("application.flagged"));

        verify(hub).push(ravi, "application", new ApplicationUpdate(app.getId(), CandidateFacingStatus.IN_REVIEW));
    }

    @Test
    void anUnclaimedApplicationHasNobodyToTell() {
        ReflectionTestUtils.setField(ravisRow, "userId", null);

        listener.onApplicationEvent(event("application.scored"));

        verify(hub, never()).push(any(), anyString(), any());
    }

    @Test
    void withNoCandidatePageOpenItDoesNotEvenLookUp() {
        when(hub.anyoneWatching()).thenReturn(false);

        listener.onApplicationEvent(event("application.scored"));

        verifyNoInteractions(applications, candidates);
    }

    @Test
    void aBrokenMessageIsLoggedNeverThrown() {
        listener.onApplicationEvent("not json");   // throwing here would poison the topic

        verify(hub, never()).push(any(), anyString(), any());
    }
}
