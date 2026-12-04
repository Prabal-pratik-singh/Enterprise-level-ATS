package com.ats.classifier;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The fit math, and the brief's own check: a pure Java backend resume ranks Backend above ML/AI. */
class RoleClassifierTest {

    private final RoleClassifier classifier = new RoleClassifier(ClassifierProperties.defaults());
    private final Archetype toy = new Archetype("toy", "Toy role", "A role for tests",
            List.of("a", "b"), List.of("c", "d", "e", "f"), List.of());
    private final List<Archetype> roles = Archetype.load(new ObjectMapper(), new SkillTaxonomy(new ObjectMapper()));

    /** A pure Java backend resume, as the extractor stores it. */
    private final Set<String> javaBackend = Set.of("java", "spring-boot", "hibernate", "sql", "postgresql", "rest-api",
            "microservices", "kafka", "docker", "junit", "maven", "git");

    private Archetype role(String id) {
        return roles.stream().filter(role -> role.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void aCoreSkillCountsTwice() {
        RoleFit fit = classifier.fit(toy, Set.of("a", "c"), null);   // (2×1 + 1) / (2×2 + 4) = 3/8

        assertThat(fit.evidence().skillCoverage()).isEqualTo(0.375);
        assertThat(fit.evidence().matchedCore()).containsExactly("a");
        assertThat(fit.evidence().matchedSupporting()).containsExactly("c");
        assertThat(fit.evidence().missingCore()).containsExactly("b");
    }

    @Test
    void withoutAVectorTheFitIsTheSkillCoverageAndSaysSo() {
        RoleFit fit = classifier.fit(toy, Set.of("a", "c"), null);

        assertThat(fit.fit()).isEqualTo(0.375);
        assertThat(fit.evidence().skillsOnly()).isTrue();
        assertThat(fit.evidence().similarity()).isNull();
    }

    @Test
    void theFitWeighsSkillsAndMeaning() {
        RoleFit fit = classifier.fit(toy, Set.of("a", "c"), 0.70);   // 0.70 rescales to 0.5

        assertThat(fit.fit()).isEqualTo(0.425);                       // 0.6 × 0.375 + 0.4 × 0.5
        assertThat(fit.evidence().skillsOnly()).isFalse();
        assertThat(fit.evidence().similarity()).isEqualTo(0.70);
    }

    @Test
    void similarityIsRescaledFromTheMeasuredBand() {
        assertThat(classifier.rescale(0.55)).isEqualTo(0.0);
        assertThat(classifier.rescale(0.70)).isEqualTo(0.5, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(classifier.rescale(0.85)).isEqualTo(1.0);
        assertThat(classifier.rescale(0.40)).isEqualTo(0.0);          // clamped
        assertThat(classifier.rescale(0.95)).isEqualTo(1.0);
    }

    @Test
    void aPureJavaBackendResumeRanksBackendAboveMlAi() {
        // skills only
        assertThat(classifier.fit(role("backend"), javaBackend, null).fit())
                .isGreaterThan(classifier.fit(role("ml-engineer"), javaBackend, null).fit());
        assertThat(classifier.topFits(roles, javaBackend, null).get(0).roleId()).isEqualTo("backend");

        // with similarities like the ones measured for a Java/Kafka application on 2026-12-04
        Map<String, Double> cosines = new HashMap<>();
        roles.forEach(role -> cosines.put(role.id(), 0.65));
        cosines.put("backend", 0.779);
        cosines.put("ml-engineer", 0.715);
        cosines.put("devops", 0.743);
        List<RoleFit> top = classifier.topFits(roles, javaBackend, cosines);
        assertThat(top.get(0).roleId()).isEqualTo("backend");
        assertThat(classifier.fit(role("backend"), javaBackend, 0.779).fit())
                .isGreaterThan(classifier.fit(role("ml-engineer"), javaBackend, 0.715).fit());
    }

    @Test
    void keepsTheTopFiveBestFirst() {
        List<RoleFit> top = classifier.topFits(roles, javaBackend, null);

        assertThat(top).hasSize(5);
        assertThat(top).extracting(RoleFit::fit).isSortedAccordingTo((a, b) -> Double.compare(b, a));
    }
}
