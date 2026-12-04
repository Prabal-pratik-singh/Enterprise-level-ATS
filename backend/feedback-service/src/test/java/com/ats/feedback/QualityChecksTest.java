package com.ats.feedback;

import java.time.YearMonth;
import java.util.List;

import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Each quality rule on its own (the brief: "unit tests: each quality rule"). */
class QualityChecksTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final QualityChecks checks = new QualityChecks(FeedbackProperties.defaults(), new SkillTaxonomy(mapper));
    private final YearMonth now = YearMonth.of(2026, 12);

    private JsonNode profile(String json) throws Exception {
        return mapper.readTree(json);
    }

    @Test
    void sectionsNeedExperienceOrProjectsEducationAndSkills() throws Exception {
        Check missing = checks.sections(profile("{\"skills\":[\"java\"]}"));
        assertThat(missing.passed()).isFalse();
        assertThat(missing.finding()).isEqualTo("Missing: experience or projects, education.");

        Check complete = checks.sections(profile("""
                {"summary":"Backend engineer","skills":["java"],"education":[{"degree":"B.Tech"}],
                 "experience":[{"title":"Engineer"}],"projects":[{"name":"Shop"}]}"""));
        assertThat(complete.passed()).isTrue();
        assertThat(complete.finding()).isEqualTo("All the main sections are there.");
    }

    @Test
    void linksAreFoundInTheResumeText() {
        assertThat(checks.links("Ravi Kumar · ravi@example.com · +91 98765 43210").passed()).isFalse();
        Check found = checks.links("linkedin.com/in/ravi · github.com/ravi");
        assertThat(found.passed()).isTrue();
        assertThat(found.finding()).isEqualTo("Links found: LinkedIn, GitHub.");
    }

    @Test
    void achievementsNeedNumbersThatAreNotYears() throws Exception {
        Check weak = checks.quantified(profile("""
                {"experience":[{"description":"Built payment APIs in 2021. Worked on the checkout team. Joined in 2019 and mentored juniors."}]}"""));
        assertThat(weak.passed()).isFalse();   // 2021 and 2019 are years, not achievements
        assertThat(weak.finding()).startsWith("0 of 3 achievement lines have a number in them");

        Check strong = checks.quantified(profile("""
                {"experience":[{"description":"Cut checkout latency by 40%. Served 1,200 merchants. Shipped 3x faster releases."}]}"""));
        assertThat(strong.passed()).isTrue();
        assertThat(strong.facts()).containsEntry("with_numbers", 3L);
    }

    @Test
    void lengthHasABand() {
        assertThat(checks.length("word ".repeat(120)).finding()).startsWith("120 words — short");
        assertThat(checks.length("word ".repeat(600)).passed()).isTrue();
        assertThat(checks.length("word ".repeat(1500)).finding()).startsWith("1500 words — long");
    }

    @Test
    void aLongUnexplainedGapBetweenRolesIsFound() throws Exception {
        Check gap = checks.gaps(profile("""
                {"experience":[{"title":"A","start_date":"2019-01","end_date":"2021-06"},
                               {"title":"B","start_date":"2022-03","current":true}]}"""), now);
        assertThat(gap.passed()).isFalse();
        assertThat(gap.finding()).contains("Jul 2021 – Feb 2022 (8 months)");

        Check overlapping = checks.gaps(profile("""
                {"experience":[{"title":"A","start_date":"2019-01","end_date":"2021-06"},
                               {"title":"B","start_date":"2021-09","end_date":"2023-01"}]}"""), now);
        assertThat(overlapping.passed()).isTrue();   // 2 months — within the 6 allowed
    }

    @Test
    void skillsNeverShownInARoleOrProjectAreListed() throws Exception {
        Check check = checks.unusedSkills(profile("""
                {"skills":["java","spring-boot","kafka","rust","haskell","go","elixir"],
                 "experience":[{"title":"Backend Engineer","description":"Java and Spring Boot services on Kafka."}]}"""));
        assertThat(check.passed()).isFalse();   // 4 unused, 3 allowed
        assertThat(check.finding()).isEqualTo("4 skill(s) listed but never shown in a role or project: rust, haskell, go,"
                + " elixir — show where you used them, or drop them.");
        assertThat(check.facts()).containsEntry("unused", 4);   // "Spring Boot" with a space counts as spring-boot
    }

    @Test
    void skillsOnlyOnTheProfileAreNamed() throws Exception {
        Check check = checks.profileOnlySkills(profile("{\"skills\":[\"java\",\"terraform\"]}"),
                profile("{\"skills\":[\"java\"]}"));
        assertThat(check.passed()).isFalse();
        assertThat(check.finding()).isEqualTo("On your profile but not in your resume file: terraform — recruiters score"
                + " the file, so add them there.");
    }

    @Test
    void theFullRunHasSevenChecks() throws Exception {
        List<Check> all = checks.run(profile("{}"), profile("{}"), "", now);
        assertThat(all).extracting(Check::id).containsExactly("sections", "links", "quantified", "length", "gaps",
                "unused_skills", "profile_only");
    }
}
