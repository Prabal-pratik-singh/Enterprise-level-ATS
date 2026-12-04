package com.ats.classifier;

import java.util.Collections;
import java.util.List;

import com.ats.embedding.EmbeddingClient;
import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The 12 roles, kept in role_archetypes in step with roles/archetypes.json. Runs once while the service
 * starts — before any listener or the backfill: a new or changed role gets its description embedded (as a
 * search query, so it compares with resumes stored as documents); a role no longer in the file is removed.
 * When anything changed, every stored fit is cleared, because any top 5 may now be different; the
 * backfill computes them again. Ollama is only needed then — an unchanged restart makes no calls.
 */
@Component
public class ArchetypeStore {

    private static final Logger log = LoggerFactory.getLogger(ArchetypeStore.class);

    private final JdbcTemplate jdbc;
    private final EmbeddingClient embeddings;
    private final ObjectMapper mapper;
    private final SkillTaxonomy taxonomy;
    private volatile List<Archetype> archetypes = List.of();

    public ArchetypeStore(JdbcTemplate jdbc, EmbeddingClient embeddings, ObjectMapper mapper, SkillTaxonomy taxonomy) {
        this.jdbc = jdbc;
        this.embeddings = embeddings;
        this.mapper = mapper;
        this.taxonomy = taxonomy;
    }

    @PostConstruct
    void sync() {
        List<Archetype> roles = Archetype.load(mapper, taxonomy);
        int changed = 0;
        for (Archetype role : roles) {
            JsonNode definition = mapper.valueToTree(role);
            List<String> stored = jdbc.query(
                    "select definition::text from role_archetypes where id = ? and embedding is not null",
                    (rs, row) -> rs.getString(1), role.id());
            if (!stored.isEmpty() && read(stored.get(0)).equals(definition)) {
                continue;   // unchanged, and its vector is there
            }
            float[] vector = embeddings.embedQuery(role.description());
            jdbc.update("""
                    insert into role_archetypes (id, name, definition, embedding, updated_at)
                    values (?, ?, ?::jsonb, ?::vector, now())
                    on conflict (id) do update set name = excluded.name, definition = excluded.definition,
                        embedding = excluded.embedding, updated_at = now()""",
                    role.id(), role.name(), definition.toString(), EmbeddingClient.toPgVector(vector));
            changed++;
        }
        int removed = jdbc.update("delete from role_archetypes where id not in ("
                + String.join(",", Collections.nCopies(roles.size(), "?")) + ")", roles.stream().map(Archetype::id).toArray());
        if (changed + removed > 0) {
            int stale = jdbc.update("delete from role_fits");
            log.info("roles: {} new or changed, {} removed — {} stored fits cleared for the backfill", changed, removed, stale);
        } else {
            log.info("roles: all {} unchanged", roles.size());
        }
        this.archetypes = roles;
    }

    public List<Archetype> archetypes() {
        return archetypes;
    }

    private JsonNode read(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored role definition is unreadable", e);
        }
    }
}
