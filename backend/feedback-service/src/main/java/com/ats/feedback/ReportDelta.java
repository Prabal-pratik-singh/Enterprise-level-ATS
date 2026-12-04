package com.ats.feedback;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The change since the previous report — "Backend Engineer fit 42% → 55%", "2 must-haves fixed: react, sql",
 * "checks passed 4/7 → 6/7", "best match 51.6% → 63.2%". Positive when there are more improvements than
 * setbacks. Pure: it compares the previous report's JSON with the new parts.
 */
public final class ReportDelta {

    public record Delta(Integer previousVersion, List<String> improvements, List<String> setbacks, boolean positive) {

        static Delta first() {
            return new Delta(null, List.of(), List.of(), false);
        }
    }

    private static final int MIN_FIT_CHANGE = 2;   // percentage points — smaller moves are noise

    public static Delta between(JsonNode previous, List<RoleFact> roles, List<MatchFeedback.Match> matches,
                                List<Check> checks) {
        if (previous == null) {
            return Delta.first();
        }
        List<String> better = new ArrayList<>();
        List<String> worse = new ArrayList<>();

        Map<String, Integer> oldFits = new HashMap<>();
        previous.path("roles").forEach(role -> oldFits.put(role.path("roleId").asText(), role.path("fitPercent").asInt()));
        for (RoleFact role : roles) {
            Integer before = oldFits.get(role.roleId());
            if (before != null && Math.abs(role.fitPercent() - before) >= MIN_FIT_CHANGE) {
                (role.fitPercent() > before ? better : worse)
                        .add(role.role() + " fit " + before + "% → " + role.fitPercent() + "%");
            }
        }

        Map<String, Set<String>> oldMissing = new HashMap<>();
        previous.path("matches").forEach(match -> {
            Set<String> missing = new LinkedHashSet<>();
            match.path("missingMustHaves").forEach(skill -> missing.add(skill.asText()));
            oldMissing.put(match.path("jobId").asText(), missing);
        });
        Set<String> fixed = new LinkedHashSet<>();
        Set<String> lost = new LinkedHashSet<>();
        for (MatchFeedback.Match match : matches) {
            Set<String> before = oldMissing.get(match.jobId().toString());
            if (before == null) {
                continue;   // a job only in one of the two reports: nothing to compare
            }
            before.stream().filter(skill -> !match.missingMustHaves().contains(skill)).forEach(fixed::add);
            match.missingMustHaves().stream().filter(skill -> !before.contains(skill)).forEach(lost::add);
        }
        if (!fixed.isEmpty()) {
            better.add(fixed.size() + " must-have" + (fixed.size() == 1 ? "" : "s") + " fixed: " + String.join(", ", fixed));
        }
        if (!lost.isEmpty()) {
            worse.add(lost.size() + " must-have" + (lost.size() == 1 ? "" : "s") + " now missing: " + String.join(", ", lost));
        }

        int passedBefore = previous.path("checks").path("passed").asInt();
        long passedNow = checks.stream().filter(Check::passed).count();
        if (passedNow != passedBefore) {
            (passedNow > passedBefore ? better : worse)
                    .add("checks passed " + passedBefore + "/" + checks.size() + " → " + passedNow + "/" + checks.size());
        }

        double bestBefore = previous.path("matches").path(0).path("score").asDouble(0);
        double bestNow = matches.isEmpty() ? 0 : matches.get(0).score();
        if (Math.abs(bestNow - bestBefore) >= MIN_FIT_CHANGE) {
            (bestNow > bestBefore ? better : worse).add("best match " + bestBefore + "% → " + bestNow + "%");
        }

        Integer version = previous.has("resumeVersion") ? previous.path("resumeVersion").asInt() : null;
        return new Delta(version, better, worse, better.size() > worse.size());
    }

    private ReportDelta() {
    }
}
