package com.ats.classifier;

import java.util.Map;

import com.ats.embedding.EmbeddingClient;
import com.ats.events.OutboxPublisher;
import com.ats.events.ProcessedEvents;
import com.ats.profile.EffectiveProfile;
import com.ats.profile.ExperienceMath;
import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spring can build the whole classifier from its config (the lesson of the 2026-12 SkillTaxonomy crash
 * loop: unit tests that build classes by hand cannot see wiring problems) — and the first start stores
 * and embeds all 12 roles.
 */
class ClassifierWiringTest {

    @Test
    void springBuildsTheClassifierAndTheFirstStartEmbedsEveryRole() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);   // empty answers: no role is stored yet
        EmbeddingClient embeddings = mock(EmbeddingClient.class);
        when(embeddings.embedQuery(anyString())).thenReturn(new float[EmbeddingClient.DIMENSIONS]);

        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("application.yml", Map.of(
                    "app.classifier.skill-weight", "0.6", "app.classifier.meaning-weight", "0.4",
                    "app.classifier.cosine-low", "0.55", "app.classifier.cosine-high", "0.85",
                    "app.classifier.core-weight", "2", "app.classifier.top", "5")));
            context.registerBean(ObjectMapper.class);
            context.registerBean(JdbcTemplate.class, () -> jdbc);
            context.registerBean(EmbeddingClient.class, () -> embeddings);
            context.registerBean(ProcessedEvents.class, () -> mock(ProcessedEvents.class));
            context.registerBean(OutboxPublisher.class, () -> mock(OutboxPublisher.class));
            context.register(SkillTaxonomy.class, ExperienceMath.class, EffectiveProfile.class);
            context.scan("com.ats.classifier");
            context.refresh();

            assertThat(context.getBean(ArchetypeStore.class).archetypes()).hasSize(12);
            assertThat(context.getBean(ClassifierProperties.class).skillWeight()).isEqualTo(0.6);
            assertThat(context.getBean(Backfill.class)).isNotNull();
            assertThat(context.getBean(ResumeEmbeddedConsumer.class)).isNotNull();
            assertThat(context.getBean(ProfileEmbeddedConsumer.class)).isNotNull();
            verify(embeddings, times(12)).embedQuery(anyString());   // every role is new on the first start
        }
    }
}
