package com.ats.feedback;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The change between two reports (the brief: "unit tests: delta calculation"). */
class ReportDeltaTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID fullStack = UUID.randomUUID();

    private JsonNode previousReport() throws Exception {
        return mapper.readTree("""
                {"resumeVersion":1,
                 "roles":[{"roleId":"backend","role":"Backend Engineer","fitPercent":42}],
                 "matches":[{"jobId":"%s","title":"Full-Stack Engineer (Node)","score":51.6,
                             "missingMustHaves":["react","express"]}],
                 "checks":{"passed":4,"total":7}}""".formatted(fullStack));
    }

    private static List<Check> checks(int passed) {
        return java.util.stream.IntStream.range(0, 7)
                .mapToObj(i -> new Check("c" + i, "check " + i, i < passed, "", Map.of())).toList();
    }

    @Test
    void anImprovedResumeShowsAPositiveDelta() throws Exception {
        ReportDelta.Delta delta = ReportDelta.between(previousReport(),
                List.of(new RoleFact("backend", "Backend Engineer", 55)),
                List.of(new MatchFeedback.Match(fullStack, "Full-Stack Engineer (Node)", 63.2, List.of(), List.of())),
                checks(6));

        assertThat(delta.improvements()).containsExactly(
                "Backend Engineer fit 42% → 55%",
                "2 must-haves fixed: react, express",
                "checks passed 4/7 → 6/7",
                "best match 51.6% → 63.2%");
        assertThat(delta.setbacks()).isEmpty();
        assertThat(delta.positive()).isTrue();
        assertThat(delta.previousVersion()).isEqualTo(1);
    }

    @Test
    void aWorseResumeIsNotPositive() throws Exception {
        ReportDelta.Delta delta = ReportDelta.between(previousReport(),
                List.of(new RoleFact("backend", "Backend Engineer", 30)),
                List.of(new MatchFeedback.Match(fullStack, "Full-Stack Engineer (Node)", 40.0,
                        List.of("react", "express", "node.js"), List.of())),
                checks(3));

        assertThat(delta.setbacks()).contains("Backend Engineer fit 42% → 30%", "1 must-have now missing: node.js",
                "checks passed 4/7 → 3/7");
        assertThat(delta.positive()).isFalse();
    }

    @Test
    void tinyMovesAreNoiseAndTheFirstReportHasNoDelta() throws Exception {
        ReportDelta.Delta same = ReportDelta.between(previousReport(),
                List.of(new RoleFact("backend", "Backend Engineer", 43)),
                List.of(new MatchFeedback.Match(fullStack, "Full-Stack Engineer (Node)", 52.0, List.of("react", "express"),
                        List.of())),
                checks(4));
        assertThat(same.improvements()).isEmpty();
        assertThat(same.setbacks()).isEmpty();

        ReportDelta.Delta first = ReportDelta.between(null, List.of(), List.of(), checks(4));
        assertThat(first.previousVersion()).isNull();
        assertThat(first.positive()).isFalse();
    }
}
