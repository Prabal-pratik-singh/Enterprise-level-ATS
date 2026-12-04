package com.ats.feedback;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** The rule thresholds and the daily LLM cap (FEEDBACK_DAILY_CAP) — see application.yml. */
@ConfigurationProperties(prefix = "app.feedback")
public record FeedbackProperties(int dailyCap, int topMatches, int minWords, int maxWords, int maxGapMonths,
                                 int minQuantified, int maxUnusedSkills) {

    /** The values in application.yml — for tests. */
    static FeedbackProperties defaults() {
        return new FeedbackProperties(5, 5, 250, 1200, 6, 3, 3);
    }

    @Configuration
    @EnableConfigurationProperties(FeedbackProperties.class)
    static class Config {
    }
}
