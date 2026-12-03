package com.ats.candidate;

import java.util.List;
import java.util.Set;

import com.ats.scoring.JobRequirements;

/**
 * Can this candidate apply with a fair chance? Read straight from the SAME rules the recruiter's ranking
 * uses, so the candidate never hears a different story:
 *   NOT_YET  — the engine's knock-out: experience under half of what the job asks (still allowed to apply,
 *              but the recruiter's ranking will put them at the bottom)
 *   PARTLY   — some must-have skills missing (each lowers the score ceiling by 25%), or experience
 *              between half and the full ask
 *   ELIGIBLE — every must-have, and at least the experience asked for
 *
 * JSON: {"level":"PARTLY","missingMustHaves":["kubernetes"],"experience":{"you":72,"asked":36},"summary":"..."}
 */
public record Eligibility(Level level, List<String> missingMustHaves, Experience experience, String summary) {

    public enum Level { ELIGIBLE, PARTLY, NOT_YET }

    /** Months of experience: the candidate's, and what the job asks (0 = no bar, e.g. fresher-friendly). */
    public record Experience(int you, int asked) {
    }

    /** skills: the candidate's skills, lower-cased exactly as the engine compares them. */
    static Eligibility of(JobRequirements job, Set<String> skills, int months, boolean knockedOut) {
        List<String> missing = job.mustHave().stream().filter(skill -> !skills.contains(skill)).toList();
        int asked = job.fresherFriendly() ? 0 : job.minExpMonths();   // the engine ignores the bar for these
        Experience experience = new Experience(months, asked);
        if (knockedOut) {
            return new Eligibility(Level.NOT_YET, missing, experience,
                    "This job asks for " + asked + " months of experience; you need at least " + (asked / 2)
                            + " to be considered — you have " + months + ".");
        }
        if (!missing.isEmpty()) {
            return new Eligibility(Level.PARTLY, missing, experience, "Missing " + String.join(", ", missing)
                    + " — each missing must-have lowers your score ceiling by 25%.");
        }
        if (months < asked) {
            return new Eligibility(Level.PARTLY, missing, experience,
                    "You have " + months + " of the " + asked + " months this job asks for.");
        }
        return new Eligibility(Level.ELIGIBLE, missing, experience, "You meet everything this job asks for.");
    }
}
