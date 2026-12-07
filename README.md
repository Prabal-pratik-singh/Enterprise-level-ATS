# ATS Pipeline — event-driven resume screening, on one laptop

A local, zero-cost, fully working demo of an enterprise Applicant Tracking System —
the kind built to screen **500K applicants per job posting** — running entirely on
Docker Compose: event-driven pipeline on Kafka, CQRS-lite read models, hybrid
keyword+semantic search, LLM extraction & rerank, fraud detection, and explainable
scoring.

The architecture is the production architecture; scale is the only demo concession.
Swapping MinIO→S3, Compose→K8s+KEDA, and Ollama→Bedrock takes the same design to
500K — config, not redesign.

**Honest demo simplifications:** one seeded demo recruiter account (sign-in since Part 2, no SSO), no ClamAV
(magic-byte validation instead), no Debezium (simple polling outbox), no
field-level encryption, no Kubernetes. The 10K load test reads its synthetic
resumes with **rules instead of the LLM** (free-tier Groq allows ~1,000 calls a
day); every real upload still goes through the LLM. The AI rerank runs in the API
service rather than the matcher (the matcher has no HTTP surface).

> The rehearsed interview walkthrough, with measured numbers: [DEMO.md](DEMO.md).

> Build status by phase: see [PROGRESS.md](PROGRESS.md).

## Run it

```bash
docker compose up -d --build
```

| Service | Where |
|---|---|
| API | http://localhost:8082 — health at `/actuator/health` |
| Kafka UI (lag visualizer) | http://localhost:8085 |
| MinIO console | http://localhost:9001 (minioadmin / minioadmin) |
| Postgres (pgvector) | localhost:5434 (ats / ats) |
| Recruiter console (container, nginx) | http://localhost:5174 — sign in with `RECRUITER_EMAIL` / `RECRUITER_PASSWORD` from `.env` |
| Candidate portal (Part 2) | http://localhost:5174/candidate |
| Mailpit — every e-mail the app sends | http://localhost:8025 |
| Ollama (from Phase 4, profile `llm`) | http://localhost:11435 |
| OpenSearch (from Phase 7, profile `search`) | http://localhost:9200 |

Host ports are picked to coexist with other local stacks; inside the compose
network the services still use their native ports (`api:8080`, `postgres:5432`,
`ollama:11434`).

Copy `.env.example` to `.env` and set `JWT_SECRET` (32+ characters, e.g.
`openssl rand -base64 48`) and `RECRUITER_PASSWORD` — the API refuses to start
without a JWT secret; everything else has working defaults.

## How it's put together

**Event-driven microservices, one Maven module per service.** The backend is a
multi-module reactor: `ats-common` (shared contracts library — domain entities,
Kafka topic catalog, event envelope, transactional outbox, Flyway migrations, the
scoring engine)
plus one independently built and deployable Spring Boot service per pipeline
stage, each with its own Docker image:

| Service | Pipeline stage (design-board name) |
|---|---|
| `api-service` | HTTP edge: Application + Job + Upload services (merged for the demo) |
| `parser-service` (Phase 3) | Parsing Service — PDF/DOCX/OCR → clean text |
| `extractor-service` (Phase 4) | Extraction Service — LLM → structured profile |
| `matcher-service` (Phase 5) | Matching Service — explainable scoring |
| `dedup-service` (Phase 6) | Deduplication Service |
| `fraud-service` (Phase 6) | Trust Service — fraud heuristics, flags never auto-reject |
| `embedder-service` (Phase 7) | Embeddings — semantic vectors |
| `indexer-service` (Phase 7) | Search Service — OpenSearch read model (CQRS) |
| `classifier-service` (Part 2, C3) | Roles a candidate fits — top 5 of 12 role types |
| `feedback-service` (Part 2, C4) | Resume feedback — one report per resume version |

Services never call each other synchronously — every hop is a Kafka event, which
is what makes `docker compose up -d --scale parser=8` a one-liner. The one
deliberate compromise vs. purist microservices: a shared PostgreSQL instance
(every stage enriches the same application record); splitting data ownership
per service is the named next step at production scale.

**Events over Kafka** (KRaft, single broker): 9 domain topics + a `.dlq` twin
each, 12 partitions per topic, keyed by `applicationId`, payloads carry S3 keys
and ids — never file bytes. State-changing writes go through a transactional
outbox relayed to Kafka, so a crash can't lose an event.

**Files in MinIO** behind the AWS SDK v2 — "S3" is an env var, uploads are
presigned PUTs so resume bytes never transit the API.

## Phase log

### Phase 1 — Infrastructure & skeleton
- Compose stack: Kafka (KRaft, dual listeners) + Kafka UI, Postgres with pgvector,
  MinIO with one-shot bucket init — healthchecks and memory limits on everything;
  OpenSearch and Ollama declared behind `search`/`llm` profiles for later phases.
- Backend skeleton: Spring Boot 3.5 / Java 21, `APP_ROLE` mechanism, actuator
  health, KafkaAdmin pre-creating all 18 topics (9 domain + 9 DLQ) at 12
  partitions, AWS SDK v2 S3 client wired to MinIO, Flyway `V1` schema — 9 tables
  including `candidate_profiles.embedding vector(768)`, the `processed_events`
  idempotency ledger, and the `outbox`.
- Docker image: multi-stage build, JRE 21 runtime with tesseract-ocr (+eng) baked
  in for the Phase 3 OCR fallback.

### Phase 2 — Apply & upload flow (presigned uploads)
- REST: `POST /api/candidates`, `POST /api/jobs/{jobId}/applications` (creates the
  application as APPLIED + `application.created` via the outbox),
  `POST /api/applications/{id}/resume/upload-url` (10-minute presigned PUT to
  `resumes/{jobId}/{appId}/v{n}/resume.{ext}` — bytes go straight to MinIO, never
  through the API), `POST .../resume/complete` (HEAD + magic-byte allowlist
  PDF/DOCX/PNG/JPG + ≤10 MB + streamed SHA-256 → resumes row + `resume.uploaded`).
- Transactional outbox is live: business rows and events commit together; a 500 ms
  relay (`FOR UPDATE SKIP LOCKED`, at-least-once) publishes envelopes
  `{event_id, event_type, occurred_at, application_id, job_id, data, schema_version}`.
- Flyway V2 seeds the demo job "Backend Engineer — Java/Kafka" (fixed UUID
  `...000000000001`) with structured must-have/nice-to-have requirements.
- `tools/seed.sh N` generates N synthetic resumes in a throwaway Python container
  (varied text templates, image-only OCR targets, 1 corrupt file and 3 planted-fraud
  resumes at N≥10) and drives the real API end to end.

### Phase 3 — Parser worker (PDF/DOCX/OCR)
- `parser-service` (the first worker microservice) consumes `resume.uploaded`:
  PDFBox extracts text while a custom stripper records every character's font
  size and ink color — hidden white/1pt keyword stuffing shows up as counters
  plus a captured sample in `parsed.json`, stored beside the resume in MinIO.
- Image-only resumes (< 100 chars/page) fall back to OCR: pages render at
  200 DPI and Tesseract reads them, with mean word confidence saved to
  `resumes.ocr_confidence`. DOCX goes through Apache Tika. Only this service's
  image carries tesseract.
- The trust rules are now real: consumers are idempotent via the
  `processed_events` ledger, and failures retry 3× then land in
  `resume.uploaded.dlq` with exception headers — a DLQ listener marks the
  application `PARSE_FAILED` with the error in its audit trail. The planted
  corrupt file proves the whole path (exactly 1 DLQ message per 20-seed).
- Success path: application → `PARSED`, `resume.parsed` emitted through the
  outbox for the Phase 4 extractor.

### Phase 4 — Extraction worker (LLM → structured profile)
- `extractor-service` turns parsed resume text into one canonical JSON profile
  per application via a **pluggable LLM layer** (`LLM_PROVIDER=ollama|groq|gemini`
  — local qwen2.5:3b by default, cloud swap is one env var; Bedrock at scale is
  the same trick).
- The LLM is never trusted: prompts declare resume text as *data, not
  instructions* (injection defense), answers are validated against a JSON
  Schema with one corrective retry, missing contacts get regex-recovered, and
  all math — overlap-aware experience months, seniority, completeness — is
  computed in Java, never by the model.
- Skills are normalized through a 150-entry taxonomy (aliases + first-release
  years); unknown spellings land in `unmatched_skills` (the taxonomy's to-do
  list — it caught OCR misreads like "rabbitmag" on day one).
- Battle scars encoded in code: Groq's 429 rate limits are treated as
  backpressure (sleep-and-retry per the server's hint), cloud model names are
  config because providers retire them, and `max-poll-records=1` keeps slow
  LLM calls inside Kafka's poll deadline. One stubborn resume that failed on
  two models was rescued by a third — pluggability as resilience, live.

### Phase 5 — Scoring engine + Recruiter Dashboard v1 (first full end-to-end demo)
- `matcher-service` scores every extracted profile against its job: six
  explainable components (skill match with **recency decay**, experience fit,
  project relevance, education, certifications, resume quality) blended by
  weights that **shift for fresher-friendly jobs** (experience's weight flows
  to projects/education). Missing must-have skills don't just lower a number —
  they **cap the final score**; hopeless mismatches are knocked out but stay
  visible. Every verdict ships with human-readable evidence chips.
- The React dashboard (Vite + Tailwind, ink-navy/marigold) shows the ranked
  table with component bars, a full report drawer (evidence, profile, audit
  timeline) and shortlist/reject buttons; new candidates **stream in live over
  SSE** as the matcher scores them — api-service relays `application.scored`
  events to open browser connections.
- A satisfying accident of honest data: the two planted fraud resumes rank
  #1 and #2 on the backend job (hidden keyword stuffing inflates skill match).
  Phase 6's Trust Service exists to take them down.

### Phase 6 — Trust layer: fraud heuristics + deduplication
- `fraud-service` (the design board's **Trust Service**) checks every extracted
  resume for things that can't all be true: two full-time jobs running in
  parallel, more years claimed than have passed since graduation, technology
  used before it was released, text hidden from humans (tiny or white ink —
  the parser records the font/colour fingerprint), and throwaway inboxes. Each
  signal has a weight; they combine like independent evidence
  (`1 − Π(1 − w)`), and a score ≥ 0.5 takes up to 50 points off the ranking and
  sends the application to a **Review Queue**. It only ever flags — a human
  clears (points come back) or confirms (rejected), and a clearance survives
  later re-checks unless genuinely new evidence appears.
- `dedup-service` finds the same person (email/phone), the same file under a
  different name (SHA-256), and copied work history: **MinHash** squeezes each
  work history into 128 numbers whose agreement estimates text overlap, and
  **LSH banding** means a new resume is only compared with the few that share a
  bucket — not all 500K. Look-alikes share a cluster id; findings flow into the
  trust score.
- Honest results: on the 34 resumes already in the system, exactly the 6
  planted fakes were flagged and the former top 4 — all fakes — dropped out of
  the lead. Building it also surfaced a real bug: PDFBox never tracked fill
  colours, so white-ink text had been invisible to the detector since Phase 3.
- Dashboard: shield badges and "−35 fraud" under scores, every flag explained
  in plain English in the drawer, the Review Queue page, and a Live Flow river
  that shows matcher, dedup and trust working in parallel.

### Phase 7 — Hybrid search: keywords + meaning (CQRS read model)
- Start it with `docker compose --profile search up -d` — OpenSearch, Ollama
  (the embedding model is pulled automatically), the embedder and the indexer.
- `embedder-service` turns every resume into 768 numbers that capture its
  **meaning** (Ollama `nomic-embed-text`), stored in pgvector. Texts about the
  same thing land close together even with different words.
- `indexer-service` keeps a search-shaped copy of every candidate in
  **OpenSearch** — the read side of CQRS. It re-reads Postgres for each change,
  so the copy is always the current truth, and Kafka batches the work (up to
  500 events or 2 seconds per bulk request).
- `GET /api/jobs/{id}/search?q=&skills=&minExp=` runs keyword search (BM25) and
  meaning search (kNN) side by side and merges them with **Reciprocal Rank
  Fusion** — positions, not scores, so the two scales never have to agree.
  Every result says where it came from: `keyword`, `semantic` or `both`.
- The proof: "event driven backend" finds candidates whose resumes never say
  "event driven" but describe Kafka work — labelled `semantic`.
- Built to degrade, not break: without Ollama it answers keyword-only (and says
  so); without OpenSearch it returns a clear 503 while the rest keeps working.
- Dashboard: a **Talent Search** page with a filter sidebar, match-source badges
  and per-list ranks.

### Phase 8 — LLM rerank, 10K load test, and what it taught us
- **LLM rerank** (`POST /api/jobs/{id}/rerank`): the top 50 candidates go to the
  model in compact evidence cards (5 per call, verdict-first schema) and each
  gets a 3-line summary, must-have coverage, depth vs breadth, red flags — and a
  score nudge of **at most ±10%**, enforced in code and by a database CHECK.
  Runs in the background; results stream to the page over SSE.
- **Fairness, found the hard way:** the model kept writing "overqualified —
  flight risk". The cause was our own Phase 5 formula, which docked experience
  for anyone with 3× the requirement and printed that label — an
  age-discrimination proxy that hit 263 of 359 candidates. Removed, everyone
  re-scored by replaying Kafka, and any AI verdict that still leans on such a
  reason is discarded whole (the candidate keeps the formula score).
- **10,000 resumes through the real API** in ~11 minutes with 0 errors
  (`./tools/seed.sh --bulk 10000`, 20 parallel workers), then
  `--scale parser=8 --scale extractor=4`. The load test found two real bugs:
  Postgres ran out of connections (workers × a default pool of 10 > 100), and the
  parser's 500-record batches outlived Kafka's poll interval so progress was
  never committed. Both fixed; the backlog drains to 0. It also showed the limits
  of one laptop honestly — partition skew and a saturated CPU meant no clean 8×
  speed-up here (see DEMO.md for how to measure it properly).
- Real resumes are protected throughout: bulk uploads take the name and email
  from the resume itself, extraction falls back to a stronger model when the
  small one returns invalid JSON, and network blips are waited out instead of
  failing the resume.

## From this laptop to 500K applicants per job

| Here | At 500K | Measured reason |
|---|---|---|
| Compose + `--scale` | Kubernetes + KEDA scaling on Kafka lag | lag is the load signal Live Flow already shows |
| 12 partitions | ≥ max consumers | one partition = one consumer at a time |
| Postgres (200 conns) | + PgBouncer, read replicas | 8 parsers already exhausted 100 connections |
| MinIO | S3 | same SDK — an env change |
| Groq free tier / Ollama | Bedrock-style provisioned throughput | ~1,000 calls/day free; 500K × ~2.5–3K tokens ≈ 1.25–1.5B tokens |
| CPU embeddings, 0.27 s each | GPU / managed embeddings | 500K × 0.27 s ≈ 37 CPU-hours |
| Polling outbox | Debezium CDC | lower latency, no polling |

## Part 2 — Candidate side

Candidates get their own portal on the same pipeline and the same scoring engine —
nothing is scored two different ways. Built one phase at a time; status in
[PROGRESS.md](PROGRESS.md).

### C1 — Candidate accounts & sign-in
- **Two sign-in tickets.** A 15-minute signed access token (a JWT, sent as
  `Authorization: Bearer …`, kept only in the page's memory) and a 7-day refresh
  ticket in an httpOnly, SameSite=Strict cookie that only `/api/auth/*` ever sees —
  the database stores just its SHA-256. Every refresh replaces the ticket; a ticket
  that comes back after being replaced signs the account out everywhere.
- **Roles: CANDIDATE, RECRUITER, ADMIN.** Every endpoint not listed as public is
  recruiter-only by default, so the dashboard now has a sign-in page (the demo
  recruiter is created from `.env`). The Part 1 apply flow stays public: applicants
  never need an account, and `seed.sh` works unchanged.
- **E-mail verification** by a 6-digit code (OTP): 10 minutes, 5 wrong tries burn it, stored only as an HMAC. **Mailpit** catches every
  mail locally — nothing leaves the laptop.
- **Account claim.** Once the e-mail is verified, every earlier application sent
  with it is linked to the account (and again at each sign-in); before verification
  nothing is linked, because anyone can type any address into a form.
- **Isolation.** A candidate reads only their own applications — someone else's
  answers 403, tested through the real security filter chain. Statuses are
  candidate-facing: a fraud flag reads "In review" (no tip-off), a rejection reads
  "Not selected".
- **Per-IP limits:** sign-in 10/min, sign-up 5/10 min, resend 3/10 min → 429 with
  `Retry-After`.
- **Candidate portal** (`/candidate`): sign-up, sign-in, the verify page, and a
  dashboard listing the claimed applications; works at phone width.

### C2 — Master profile & profile resume
- **A resume for the candidate, not for a job.** It is uploaded to `profiles/{account}/v{n}/`
  with the same checks as an application resume and read by the **same parser and extractor**,
  on topics of its own (`profile.resume.uploaded` → `profile.resume.parsed` → `profile.changed`
  → `profile.embedded`) — so the application-only services (matcher, fraud, dedup, indexer)
  never see it. Every event now says what it is about: `subject_type` APPLICATION or PROFILE.
- **One profile per account,** rebuilt from each new version; a failed upload never wipes a
  good profile, and an older version's late answer never replaces a newer one.
- **Your fixes survive re-uploads.** Add or remove a skill, correct a job's dates (keyed by
  company + title, so a re-parse that reorders jobs keeps them); experience months, seniority
  and completeness are recomputed. One shared function builds this effective profile for the
  page, the search vector and the next phases.
- **Live status:** the "My Resume" page follows Uploaded → Read → Profile built → Searchable
  over SSE, per account, without polling.

### C3 — Roles you fit
- **12 role types** — Backend, Frontend, Full-Stack, Mobile, Data Engineer, Data Analyst, ML/AI, DevOps/Cloud,
  QA/Test, Security, Embedded, Business Analyst — each with core and supporting skills (`roles/archetypes.json`).
- **fit = 60 % skills + 40 % meaning:** the share of the role's skills on the profile (core skills count double),
  plus how close the resume's meaning vector is to the role's description (pgvector cosine, rescaled from the
  measured 0.55–0.85 band so it actually separates roles).
- A new **classifier service** keeps the top 5 per profile and per application, with matched and missing
  skills; every start backfills what is missing. The dashboard shows a **Roles you fit** card.

### C4 — Resume feedback
- **A report per resume version:** the top 5 open jobs (Part 1 scoring engine) with missing must-haves and
  weak areas; seven rule checks with no LLM (sections, links, numbers in achievements, length, gaps, skills
  never shown in a role, skills only on the profile); 5–8 written suggestions; and what changed since the last
  version ("Full-Stack fit 46% → 71%, 2 must-haves fixed").
- **The LLM only sees computed facts** — never resume text — and an answer with a score that is not in the
  facts is rejected. `FEEDBACK_DAILY_CAP` (default 5) LLM calls per candidate a day; profile edits spend none.

### C5 — Job board
- **Open jobs ranked by fit.** `GET /api/candidate/jobs?q=&location=&minMatch=` scores the
  candidate's profile — their own fixes included — against every open job with the **same
  scoring engine** as the recruiter's ranking (it now lives in `ats-common`), best match first.
  A closed job is never shown.
- **Eligibility in plain words,** from the engine's own rules: *Eligible* (every must-have and
  enough experience), *Partly* (a missing must-have, or between half and the full experience
  asked), *Not yet* (under half the experience asked — the engine's knock-out). Each job also
  shows the engine's reasons and whether the candidate already applied.
- Jobs have a **location** and an **OPEN / CLOSED status**; 9 more demo jobs are seeded (one closed).
- **One-click apply.** `POST /api/candidate/jobs/{id}/apply` turns the profile resume into a normal
  application: MinIO copies the file, then the same code as a form application runs, so the pipeline
  cannot tell the difference. The e-mail must be verified; applying twice answers 409, even for two
  clicks at the same moment. Recruiters score the resume file, not the candidate's own edits.
- **Application tracker.** Each application's timeline — Applied → Resume received → Resume read →
  In review, or Not selected — updates live on the candidate's open page. Fraud and duplicate checks,
  the AI rerank and shortlists never show.
- **In the portal:** a Jobs page (match badge, eligibility, missing skills, "why this match", filters, Apply)
  and My applications (each timeline, updating on its own). Works at phone width.
- **"Why not selected" — only if the employer opts in.** A recruiter switch per job; when on, a candidate who
  was not selected sees the matcher's breakdown and missing must-haves (never the fraud or AI-rerank side).
  Switched off — or after a confirmed fraud — they see only "Not selected", with nothing hinting why.
