-- Part 2 C4: one feedback report per profile resume version — top matches with gaps, rule checks,
-- written suggestions (facts only) and the change against the previous report.
CREATE TABLE feedback_reports (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    candidate_id   UUID        NOT NULL REFERENCES users (id),   -- the candidate's account
    resume_version INT         NOT NULL,                         -- profile_resumes.version it was made from
    report         JSONB       NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (candidate_id, resume_version)
);
