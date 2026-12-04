-- Part 2 C3: "which roles does this person really fit?"
-- role_archetypes: the 12 roles from the classifier's roles/archetypes.json, kept in sync at its start;
-- the description is embedded (as a search query) so it can be compared with resume vectors.
CREATE TABLE role_archetypes (
    id         TEXT PRIMARY KEY,               -- 'backend', 'data-analyst', ...
    name       TEXT NOT NULL,
    definition JSONB NOT NULL,                 -- description, core, supporting, seniority_signals (normalised)
    embedding  vector(768),                    -- nomic-embed-text, the description as a query
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- role_fits: the top 5 roles per application (Part 1) or candidate profile (Part 2).
-- fit = 0.6 x skill coverage + 0.4 x rescaled meaning similarity (weights in the classifier's config).
CREATE TABLE role_fits (
    subject_type TEXT        NOT NULL CHECK (subject_type IN ('APPLICATION', 'PROFILE')),
    subject_id   UUID        NOT NULL,         -- an application id, or a candidate's account id
    role_id      TEXT        NOT NULL REFERENCES role_archetypes (id) ON DELETE CASCADE,
    fit          NUMERIC     NOT NULL,         -- 0..1
    evidence     JSONB       NOT NULL,         -- matched / missing skills, similarity
    computed_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (subject_type, subject_id, role_id)
);
