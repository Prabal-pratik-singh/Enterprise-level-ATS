package com.ats.classifier;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** roles/archetypes.json: the brief's 12 roles, written exactly the way resumes store skills. */
class ArchetypesTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final SkillTaxonomy taxonomy = new SkillTaxonomy(mapper);
    private final List<Archetype> roles = Archetype.load(mapper, taxonomy);

    @Test
    void theTwelveRolesOfTheBrief() {
        assertThat(roles).extracting(Archetype::id).containsExactly("backend", "frontend", "full-stack", "mobile",
                "data-engineer", "data-analyst", "ml-engineer", "devops", "qa", "security", "embedded", "business-analyst");
        assertThat(roles).allSatisfy(role -> assertThat(role.core()).hasSizeGreaterThanOrEqualTo(3));
    }

    @Test
    void theFileAlreadyUsesTheNormalisedNames() throws Exception {
        // what you read in the file is what is compared — no "Spring Boot" that silently becomes "spring-boot"
        JsonNode file;
        try (InputStream in = getClass().getResourceAsStream(Archetype.FILE)) {
            file = mapper.readTree(in);
        }
        for (int i = 0; i < roles.size(); i++) {
            assertThat(roles.get(i).core()).as(roles.get(i).id()).isEqualTo(names(file.get(i).path("core")));
            assertThat(roles.get(i).supporting()).as(roles.get(i).id()).isEqualTo(names(file.get(i).path("supporting")));
        }
    }

    @Test
    void theSkillsTheDictionaryDoesNotKnowYetAreTheAgreedFew() {
        // agreed for C3: no dictionary change; these match a resume that spells them the same way
        Set<String> unknown = new TreeSet<>();
        roles.forEach(role -> {
            role.core().stream().filter(skill -> taxonomy.canonical(skill).isEmpty()).forEach(unknown::add);
            role.supporting().stream().filter(skill -> taxonomy.canonical(skill).isEmpty()).forEach(unknown::add);
        });
        assertThat(unknown).containsExactlyInAnyOrder("excel", "tableau", "power bi", "statistics", "owasp",
                "penetration testing", "burp suite", "cryptography", "network security", "rtos", "microcontrollers",
                "requirements gathering", "jira", "confluence", "stakeholder management", "uml");
    }

    private static List<String> names(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(node -> out.add(node.asText()));
        return out;
    }
}
