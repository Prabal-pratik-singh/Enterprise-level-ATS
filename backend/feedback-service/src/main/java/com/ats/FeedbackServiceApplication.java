package com.ats;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Resume feedback (Part 2 C4): honest, specific feedback grounded in real numbers — after each new profile
 * resume is read and classified, a report of top matches with gaps, rule checks and written suggestions.
 */
@SpringBootApplication
public class FeedbackServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FeedbackServiceApplication.class, args);
    }
}
