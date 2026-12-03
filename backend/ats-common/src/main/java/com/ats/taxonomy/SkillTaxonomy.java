package com.ats.taxonomy;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * The skill dictionary (resources/taxonomy/skills.json): ~150 canonical skills,
 * their aliases, and the year each tech first existed. Used by the extractor
 * (normalize LLM output), the matcher (compare against job requirements) and
 * the fraud service (anachronism check: "10 years of Kubernetes" before 2014+10
 * is impossible).
 */
@Component
public class SkillTaxonomy {

    /** One entry of skills.json. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Entry(@JsonProperty("name") String name,
                 @JsonProperty("aliases") List<String> aliases,
                 @JsonProperty("first_release_year") Integer firstReleaseYear) {
    }

    private final Map<String, String> aliasToCanonical = new HashMap<>(); // normalized spelling -> canonical name
    private final Map<String, Integer> releaseYears = new HashMap<>();    // canonical name -> first year it existed

    @Autowired   // two constructors: tell Spring this is the one it uses (the other is for tests)
    public SkillTaxonomy(ObjectMapper mapper) {
        this(load(mapper));
    }

    /** Builds the lookup from a list of entries (the real file, or a small list in a test). */
    SkillTaxonomy(List<Entry> entries) {
        for (Entry entry : entries) {
            // The canonical name is also a valid spelling of itself
            register(entry.name(), entry.name());
            if (entry.aliases() != null) {
                for (String alias : entry.aliases()) {
                    register(alias, entry.name());
                }
            }
            if (entry.firstReleaseYear() != null) {
                releaseYears.put(entry.name(), entry.firstReleaseYear());
            }
        }
    }

    private static List<Entry> load(ObjectMapper mapper) {
        try (InputStream in = SkillTaxonomy.class.getResourceAsStream("/taxonomy/skills.json")) {
            return mapper.readValue(in, new TypeReference<List<Entry>>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException("failed to load skills taxonomy", e);
        }
    }

    /** "ReactJS" → "react"; "Spring Boot" → "spring-boot"; unknown → empty. */
    public Optional<String> canonical(String rawSkill) {
        if (rawSkill == null || rawSkill.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(aliasToCanonical.get(normalize(rawSkill)));
    }

    /** Every canonical skill name, A→Z — the job form's autocomplete list. */
    public List<String> canonicalNames() {
        return aliasToCanonical.values().stream().distinct().sorted().toList(); // every alias points at a canonical
    }

    /** Year this tech first existed — the fraud service's anachronism reference. */
    public Optional<Integer> firstReleaseYear(String canonicalName) {
        return Optional.ofNullable(releaseYears.get(canonicalName));
    }

    /**
     * Two different skills must never share a spelling — that silently made "C++" read as "C#".
     * Refusing to start is better than scoring people on the wrong skill.
     */
    private void register(String spelling, String canonical) {
        String previous = aliasToCanonical.put(normalize(spelling), canonical);
        if (previous != null && !previous.equals(canonical)) {
            throw new IllegalStateException("skill spelling \"" + spelling + "\" is claimed by both "
                    + previous + " and " + canonical);
        }
    }

    /**
     * Collapse spelling differences: lowercase + drop everything that isn't a
     * letter or digit. "Node.JS", "node js" and "NodeJS" all become "nodejs".
     * "+" and "#" are spelled out first, so "C++" (cplusplus), "C#" (csharp) and "C" stay apart.
     */
    static String normalize(String raw) {
        return raw.toLowerCase()
                .replace("+", "plus")
                .replace("#", "sharp")
                .replaceAll("[^a-z0-9]", "");
    }
}
