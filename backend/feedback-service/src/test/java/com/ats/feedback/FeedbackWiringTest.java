package com.ats.feedback;

import java.util.Map;

import com.ats.config.S3Properties;
import com.ats.domain.JobRepository;
import com.ats.llm.LlmClient;
import com.ats.profile.EffectiveProfile;
import com.ats.profile.ExperienceMath;
import com.ats.taxonomy.SkillTaxonomy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.services.s3.S3Client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Spring can build the whole feedback service from its config — the outage lesson, again. */
class FeedbackWiringTest {

    @Test
    void springBuildsTheFeedbackService() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("application.yml", Map.of(
                    "app.feedback.daily-cap", "5", "app.feedback.top-matches", "5", "app.feedback.min-words", "250",
                    "app.feedback.max-words", "1200", "app.feedback.max-gap-months", "6",
                    "app.feedback.min-quantified", "3", "app.feedback.max-unused-skills", "3")));
            context.registerBean(ObjectMapper.class);
            context.registerBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class));
            context.registerBean(S3Client.class, () -> mock(S3Client.class));
            context.registerBean(S3Properties.class, () -> mock(S3Properties.class));
            context.registerBean(LlmClient.class, () -> mock(LlmClient.class));
            context.registerBean(JobRepository.class, () -> mock(JobRepository.class));
            context.register(SkillTaxonomy.class, ExperienceMath.class, EffectiveProfile.class);
            context.scan("com.ats.scoring", "com.ats.feedback");
            context.refresh();

            assertThat(context.getBean(ProfileClassifiedConsumer.class)).isNotNull();
            assertThat(context.getBean(FeedbackProperties.class).dailyCap()).isEqualTo(5);
        }
    }
}
