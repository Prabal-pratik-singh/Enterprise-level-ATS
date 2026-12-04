package com.ats.classifier;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * The backfill: every time the service starts, classify each application (whose resume was read) and each
 * profile that has no role fits yet. The first start classifies everything; later ones only what is
 * missing — so "restart the classifier" is the backfill command. Pages are walked by id, so a subject that
 * fails is skipped once and logged, never retried forever.
 */
@Component
public class Backfill implements ApplicationRunner {

    static final int PAGE = 500;

    private static final Logger log = LoggerFactory.getLogger(Backfill.class);

    private final Subjects subjects;
    private final ArchetypeStore store;
    private final RoleClassifier classifier;
    private final RoleFitWriter writer;

    public Backfill(Subjects subjects, ArchetypeStore store, RoleClassifier classifier, RoleFitWriter writer) {
        this.subjects = subjects;
        this.store = store;
        this.classifier = classifier;
        this.writer = writer;
    }

    @Override
    public void run(ApplicationArguments args) {
        long started = System.currentTimeMillis();
        int applications = 0;
        int failed = 0;
        UUID after = null;
        for (List<Subjects.Subject> page = subjects.applicationsWithoutFits(null, PAGE); !page.isEmpty();
                page = subjects.applicationsWithoutFits(after, PAGE)) {
            for (Subjects.Subject subject : page) {
                after = subject.id();
                if (classify(RoleFitWriter.APPLICATION, subject)) {
                    applications++;
                } else {
                    failed++;
                }
            }
            log.info("backfill: {} applications classified so far", applications);
        }
        int profiles = 0;
        for (UUID userId : subjects.profilesWithoutFits()) {
            Subjects.Subject subject = subjects.profile(userId).orElse(null);
            if (subject != null && classify(RoleFitWriter.PROFILE, subject)) {
                profiles++;
            } else {
                failed++;
            }
        }
        log.info("backfill done in {} s: {} applications and {} profiles classified, {} failed",
                (System.currentTimeMillis() - started) / 1000, applications, profiles, failed);
    }

    private boolean classify(String subjectType, Subjects.Subject subject) {
        try {
            writer.replace(null, null, subjectType, subject.id(),
                    classifier.topFits(store.archetypes(), subject.skills(), subject.cosines()));
            return true;
        } catch (RuntimeException e) {
            log.warn("backfill: {} {} not classified: {}", subjectType, subject.id(), e.getMessage());
            return false;
        }
    }
}
