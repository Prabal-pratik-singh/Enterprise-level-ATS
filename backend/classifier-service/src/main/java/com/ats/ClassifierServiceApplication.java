package com.ats;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Role classifier (Part 2 C3): answers "which roles does this person really fit?" for every candidate
 * profile and every Part 1 application — the top 5 of 12 role archetypes, with matched and missing skills.
 */
@SpringBootApplication
public class ClassifierServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(ClassifierServiceApplication.class, args);
    }
}
