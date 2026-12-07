package com.ats.indexer;

import com.ats.config.SchedulingConfig;
import com.ats.domain.ApplicationEventRepository;
import com.ats.search.OpenSearchClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Spring can build the indexer, its repair job's schedule included — a changed bean must still start. */
class IndexerWiringTest {

    @Test
    void springBuildsTheIndexerWithItsRepairJob() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(ObjectMapper.class);
            context.registerBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class));
            context.registerBean(OpenSearchClient.class, () -> mock(OpenSearchClient.class));
            context.registerBean(ApplicationEventRepository.class, () -> mock(ApplicationEventRepository.class));
            context.register(SchedulingConfig.class);   // parses the @Scheduled delays
            context.scan("com.ats.indexer");
            context.refresh();

            assertThat(context.getBean(IndexRepair.class)).isNotNull();
            assertThat(context.getBean(ChangeEventsConsumer.class)).isNotNull();
        }
    }
}
