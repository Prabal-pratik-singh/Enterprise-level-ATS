package com.ats.classifier;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * One of the 12 roles in roles/archetypes.json. Skill names are normalised the way resumes are — the
 * dictionary's canonical name when it knows the skill, the trimmed lower-case spelling when it does not
 * (Excel, Tableau, OWASP …), the same rule the extractor and the job form use.
 */
public record Archetype(String id, String name, String description, List<String> core, List<String> supporting,
                        @JsonProperty("seniority_signals") List<String> senioritySignals) {

    static final String FILE = "/roles/archetypes.json";

    /** Reads, normalises and checks the file; a broken file stops the start, it is never half-used. */
    public static List<Archetype> load(ObjectMapper mapper, SkillTaxonomy taxonomy) {
        List<Archetype> raw;
        try (InputStream in = Archetype.class.getResourceAsStream(FILE)) {
            if (in == null) {
                throw new IllegalStateException(FILE + " is missing");
            }
            raw = mapper.readValue(in, new TypeReference<List<Archetype>>() { });
        } catch (IOException e) {
            throw new IllegalStateException(FILE + " is unreadable", e);
        }
        Set<String> ids = new HashSet<>();
        List<Archetype> roles = new ArrayList<>();
        for (Archetype role : raw) {
            if (role.id() == null || !ids.add(role.id())) {
                throw new IllegalStateException("role ids must be present and unique: " + role.id());
            }
            if (role.description() == null || role.description().isBlank() || role.core() == null || role.core().isEmpty()) {
                throw new IllegalStateException("role " + role.id() + " needs a description and core skills");
            }
            Archetype normal = new Archetype(role.id(), role.name(), role.description().trim(),
                    normalise(role.core(), taxonomy), normalise(role.supporting(), taxonomy),
                    normalise(role.senioritySignals(), taxonomy));
            if (normal.core().stream().anyMatch(normal.supporting()::contains)) {
                throw new IllegalStateException("role " + role.id() + " lists a skill as both core and supporting");
            }
            roles.add(normal);
        }
        return List.copyOf(roles);
    }

    private static List<String> normalise(List<String> skills, SkillTaxonomy taxonomy) {
        if (skills == null) {
            return List.of();
        }
        return skills.stream()
                .map(skill -> taxonomy.canonical(skill).orElse(skill.trim().toLowerCase(Locale.ROOT)))
                .distinct()
                .toList();
    }
}
