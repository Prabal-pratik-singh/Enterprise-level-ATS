package com.ats.embedder;

import com.ats.config.SchedulingConfig;
import com.ats.domain.ApplicationEventRepository;
import com.ats.domain.CandidateProfileRepository;
import com.ats.domain.MasterProfileRepository;
import com.ats.embedding.EmbeddingClient;
import com.ats.events.OutboxPublisher;
import com.ats.events.ProcessedEvents;
import com.ats.profile.EffectiveProfile;
import com.ats.profile.ExperienceMath;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Spring can build the embedder, its repair job's schedule included — a changed bean must still start. */
class EmbedderWiringTest {

    @Test
    void springBuildsTheEmbedderWithItsRepairJob() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ObjectMapper.class);
            context.registerBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class));
            context.registerBean(ProcessedEvents.class, () -> mock(ProcessedEvents.class));
            context.registerBean(CandidateProfileRepository.class, () -> mock(CandidateProfileRepository.class));
            context.registerBean(MasterProfileRepository.class, () -> mock(MasterProfileRepository.class));
            context.registerBean(ApplicationEventRepository.class, () -> mock(ApplicationEventRepository.class));
            context.registerBean(OutboxPublisher.class, () -> mock(OutboxPublisher.class));
            context.registerBean(EmbeddingClient.class, () -> mock(EmbeddingClient.class));
            context.register(ExperienceMath.class, EffectiveProfile.class, SchedulingConfig.class);
            context.scan("com.ats.embedder");
            context.refresh();

            assertThat(context.getBean(EmbedRepair.class)).isNotNull();
            assertThat(context.getBean(ResumeExtractedConsumer.class)).isNotNull();
        }
    }
}
