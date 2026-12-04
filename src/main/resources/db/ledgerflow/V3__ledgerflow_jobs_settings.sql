-- Configuracao de conciliacao por organizacao e fila persistente de processamentos.
CREATE TABLE reconciliation_settings (
    organization_id BIGINT PRIMARY KEY REFERENCES organizations(id),
    window_days     INT           NOT NULL DEFAULT 3    CHECK (window_days BETWEEN 0 AND 30),
    auto_threshold  NUMERIC(4,3)  NOT NULL DEFAULT 0.900 CHECK (auto_threshold BETWEEN 0.5 AND 1),
    min_score       NUMERIC(4,3)  NOT NULL DEFAULT 0.500 CHECK (min_score BETWEEN 0 AND 1),
    margin          NUMERIC(4,3)  NOT NULL DEFAULT 0.050 CHECK (margin BETWEEN 0 AND 0.5),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CHECK (min_score <= auto_threshold)
);

CREATE TABLE jobs (
    id              BIGSERIAL PRIMARY KEY,
    organization_id BIGINT       NOT NULL REFERENCES organizations(id),
    kind            VARCHAR(30)  NOT NULL CHECK (kind IN ('IMPORT_STATEMENT','RECONCILE_AUTO')),
    idempotency_key VARCHAR(100) NOT NULL,
    status          VARCHAR(10)  NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
    actor           VARCHAR(160) NOT NULL,
    params          JSONB        NOT NULL DEFAULT '{}'::jsonb,
    payload         BYTEA,
    attempts        INT          NOT NULL DEFAULT 0,
    max_attempts    INT          NOT NULL DEFAULT 3 CHECK (max_attempts BETWEEN 1 AND 10),
    run_after       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    locked_by       VARCHAR(60),
    locked_until    TIMESTAMPTZ,
    result          TEXT,
    last_error      VARCHAR(500),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at     TIMESTAMPTZ,
    UNIQUE (organization_id, idempotency_key)
);
CREATE INDEX ix_jobs_ready ON jobs (run_after, id) WHERE status = 'QUEUED';
CREATE INDEX ix_jobs_running ON jobs (locked_until) WHERE status = 'RUNNING';
CREATE INDEX ix_jobs_org ON jobs (organization_id, id DESC);

CREATE TABLE job_attempts (
    id          BIGSERIAL PRIMARY KEY,
    job_id      BIGINT       NOT NULL REFERENCES jobs(id),
    attempt     INT          NOT NULL,
    worker      VARCHAR(60)  NOT NULL,
    started_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at TIMESTAMPTZ,
    outcome     VARCHAR(12)  NOT NULL DEFAULT 'RUNNING' CHECK (outcome IN ('RUNNING','SUCCEEDED','FAILED','ABANDONED')),
    error       VARCHAR(500),
    UNIQUE (job_id, attempt)
);
