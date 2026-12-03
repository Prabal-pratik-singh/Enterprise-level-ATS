package com.ats.candidate;

import java.util.Set;

import com.ats.scoring.JobRequirements;
import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static com.ats.candidate.Eligibility.Level.ELIGIBLE;
import static com.ats.candidate.Eligibility.Level.NOT_YET;
import static com.ats.candidate.Eligibility.Level.PARTLY;
import static org.assertj.core.api.Assertions.assertThat;

/** The three eligibility levels, read from the same requirements the matcher scores with. */
class EligibilityTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SkillTaxonomy taxonomy = new SkillTaxonomy(mapper);

    private static final String DEVOPS = """
            {"must_have":["docker","kubernetes","terraform"],"nice_to_have":["aws"],
             "min_exp_months":24,"fresher_friendly":false}""";

    private JobRequirements job(String json) throws Exception {
        return JobRequirements.parse(mapper.readTree(json), taxonomy);
    }

    @Test
    void theEnginesKnockOutIsNotYetAndSaysWhatIsNeeded() throws Exception {
        Eligibility result = Eligibility.of(job(DEVOPS), Set.of("docker", "kubernetes", "terraform"), 0, true);

        assertThat(result.level()).isEqualTo(NOT_YET);
        assertThat(result.summary()).contains("at least 12").contains("you have 0");
        assertThat(result.experience()).isEqualTo(new Eligibility.Experience(0, 24));
    }

    @Test
    void aMissingMustHaveIsPartlyAndNamesTheSkill() throws Exception {
        Eligibility result = Eligibility.of(job(DEVOPS), Set.of("docker", "terraform", "java"), 72, false);

        assertThat(result.level()).isEqualTo(PARTLY);
        assertThat(result.missingMustHaves()).containsExactly("kubernetes");
        assertThat(result.summary()).contains("kubernetes");
    }

    @Test
    void betweenHalfAndTheFullAskIsPartly() throws Exception {
        Eligibility result = Eligibility.of(job(DEVOPS), Set.of("docker", "kubernetes", "terraform"), 18, false);

        assertThat(result.level()).isEqualTo(PARTLY);
        assertThat(result.missingMustHaves()).isEmpty();
        assertThat(result.summary()).contains("18 of the 24 months");
    }

    @Test
    void everyMustHaveAndEnoughExperienceIsEligible() throws Exception {
        // 72 months against an ask of 24: more experience is never a minus
        Eligibility result = Eligibility.of(job(DEVOPS), Set.of("docker", "kubernetes", "terraform"), 72, false);

        assertThat(result.level()).isEqualTo(ELIGIBLE);
        assertThat(result.experience()).isEqualTo(new Eligibility.Experience(72, 24));
    }

    @Test
    void aFresherFriendlyJobHasNoExperienceBar() throws Exception {
        JobRequirements qa = job("""
                {"must_have":["selenium","java"],"min_exp_months":12,"fresher_friendly":true}""");

        Eligibility result = Eligibility.of(qa, Set.of("selenium", "java"), 0, false);

        assertThat(result.level()).isEqualTo(ELIGIBLE);
        assertThat(result.experience().asked()).isZero();   // the engine ignores the bar for these jobs too
    }
}
