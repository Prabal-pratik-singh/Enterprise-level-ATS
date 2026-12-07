package com.ats.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The ranked table can be narrowed to one status. Live Flow lists every unreadable resume this way — they
 * have no score, so on a 10,000-applicant job they never appear on the first page of the ranking.
 */
class RecruiterControllerTest {

    private final CandidateQueryService query = mock(CandidateQueryService.class);
    private final RecruiterController controller = new RecruiterController(query, null, null, null, null, null, null);
    private final UUID backend = UUID.randomUUID();

    @Test
    void aStatusNarrowsTheListAndItsTotal() {
        when(query.countForJob(backend, "PARSE_FAILED")).thenReturn(7L);
        when(query.pageForJob(backend, "PARSE_FAILED", 0, 200)).thenReturn(List.of());

        Map<String, Object> response = controller.candidates(backend, "score", 0, 200, "PARSE_FAILED");

        assertThat(response).containsEntry("total", 7L);
        verify(query).pageForJob(backend, "PARSE_FAILED", 0, 200);
    }

    @Test
    void withoutAStatusEveryoneIsListedAsBefore() {
        when(query.countForJob(backend, null)).thenReturn(10_375L);

        Map<String, Object> response = controller.candidates(backend, "score", 2, 500, null);

        assertThat(response).containsEntry("total", 10_375L).containsEntry("page", 2);
        verify(query).pageForJob(backend, null, 2, 200);   // a page is still capped at 200
    }
}
