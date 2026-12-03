-- LedgerFlow: modelo relacional proprio, somente PostgreSQL. Todos os dados sao ficticios.
CREATE TABLE organizations (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(120) NOT NULL UNIQUE,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE accounts (
    id              BIGSERIAL PRIMARY KEY,
    organization_id BIGINT       NOT NULL REFERENCES organizations(id),
    code            VARCHAR(20)  NOT NULL,
    name            VARCHAR(120) NOT NULL,
    type            VARCHAR(12)  NOT NULL CHECK (type IN ('ASSET','LIABILITY','EQUITY','REVENUE','EXPENSE')),
    parent_id       BIGINT,
    UNIQUE (organization_id, code),
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, parent_id) REFERENCES accounts (organization_id, id)
);

CREATE TABLE journal_entries (
    id              BIGSERIAL PRIMARY KEY,
    organization_id BIGINT       NOT NULL REFERENCES organizations(id),
    posted_on       DATE         NOT NULL,
    description     VARCHAR(255) NOT NULL,
    external_ref    VARCHAR(80),
    reversal_of_id  BIGINT,
    idempotency_key VARCHAR(80)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (organization_id, idempotency_key),
    UNIQUE (organization_id, id),
    UNIQUE (reversal_of_id),
    FOREIGN KEY (organization_id, reversal_of_id) REFERENCES journal_entries (organization_id, id)
);
CREATE INDEX ix_entries_org_date ON journal_entries (organization_id, posted_on);

CREATE TABLE journal_lines (
    id              BIGSERIAL PRIMARY KEY,
    organization_id BIGINT        NOT NULL,
    entry_id        BIGINT        NOT NULL,
    account_id      BIGINT        NOT NULL,
    side            CHAR(1)       NOT NULL CHECK (side IN ('D','C')),
    amount          NUMERIC(19,2) NOT NULL CHECK (amount > 0),
    FOREIGN KEY (organization_id, entry_id)   REFERENCES journal_entries (organization_id, id),
    FOREIGN KEY (organization_id, account_id) REFERENCES accounts (organization_id, id)
);
CREATE INDEX ix_lines_entry ON journal_lines (entry_id);
CREATE INDEX ix_lines_account ON journal_lines (organization_id, account_id);

CREATE TABLE statement_imports (
    id              BIGSERIAL PRIMARY KEY,
    organization_id BIGINT       NOT NULL REFERENCES organizations(id),
    file_name       VARCHAR(255) NOT NULL,
    sha256          CHAR(64)     NOT NULL,
    format          VARCHAR(4)   NOT NULL CHECK (format IN ('CSV','OFX')),
    accepted        INT          NOT NULL DEFAULT 0,
    rejected        INT          NOT NULL DEFAULT 0,
    duplicates      INT          NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    UNIQUE (organization_id, sha256),
    UNIQUE (organization_id, id)
);

CREATE TABLE bank_transactions (
    id              BIGSERIAL PRIMARY KEY,
    organization_id BIGINT        NOT NULL REFERENCES organizations(id),
    import_id       BIGINT,
    external_ref    VARCHAR(80),
    booked_on       DATE          NOT NULL,
    amount          NUMERIC(19,2) NOT NULL CHECK (amount <> 0),
    description     VARCHAR(255)  NOT NULL,
    dedupe_hash     CHAR(64)      NOT NULL,
    UNIQUE (organization_id, dedupe_hash),
    UNIQUE (organization_id, id),
    FOREIGN KEY (organization_id, import_id) REFERENCES statement_imports (organization_id, id)
);
CREATE INDEX ix_bank_org_amount_date ON bank_transactions (organization_id, amount, booked_on);

CREATE TABLE reconciliation_matches (
    id                  BIGSERIAL PRIMARY KEY,
    organization_id     BIGINT       NOT NULL,
    bank_transaction_id BIGINT       NOT NULL UNIQUE,
    journal_entry_id    BIGINT       NOT NULL UNIQUE,
    status              VARCHAR(6)   NOT NULL CHECK (status IN ('AUTO','MANUAL')),
    score               NUMERIC(4,3) NOT NULL CHECK (score BETWEEN 0 AND 1),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    FOREIGN KEY (organization_id, bank_transaction_id) REFERENCES bank_transactions (organization_id, id),
    FOREIGN KEY (organization_id, journal_entry_id)    REFERENCES journal_entries (organization_id, id)
);

CREATE TABLE audit_log (
    id              BIGSERIAL PRIMARY KEY,
    organization_id BIGINT      NOT NULL REFERENCES organizations(id),
    actor           VARCHAR(80) NOT NULL,
    action          VARCHAR(40) NOT NULL,
    entity          VARCHAR(40) NOT NULL,
    entity_id       BIGINT,
    details         JSONB       NOT NULL DEFAULT '{}'::jsonb,
    at              TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_org_at ON audit_log (organization_id, at);

-- Imutabilidade: lancamentos, linhas e auditoria nao podem ser alterados nem excluidos.
CREATE FUNCTION lf_forbid_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'registro imutavel: % em % nao e permitido', TG_OP, TG_TABLE_NAME USING ERRCODE = 'P0001';
END $$;

CREATE TRIGGER trg_entries_immutable BEFORE UPDATE OR DELETE ON journal_entries FOR EACH ROW EXECUTE FUNCTION lf_forbid_change();
CREATE TRIGGER trg_lines_immutable   BEFORE UPDATE OR DELETE ON journal_lines   FOR EACH ROW EXECUTE FUNCTION lf_forbid_change();
CREATE TRIGGER trg_audit_immutable   BEFORE UPDATE OR DELETE ON audit_log       FOR EACH ROW EXECUTE FUNCTION lf_forbid_change();

-- Partidas dobradas: no COMMIT, soma de debitos = soma de creditos e pelo menos duas linhas.
CREATE FUNCTION lf_check_entry_balanced() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_entry BIGINT;
    v_diff  NUMERIC(19,2);
    v_count INT;
BEGIN
    IF TG_TABLE_NAME = 'journal_lines' THEN
        v_entry := NEW.entry_id;
    ELSE
        v_entry := NEW.id;
    END IF;
    SELECT COALESCE(SUM(CASE side WHEN 'D' THEN amount ELSE -amount END), 0), COUNT(*)
      INTO v_diff, v_count FROM journal_lines WHERE entry_id = v_entry;
    IF v_count < 2 OR v_diff <> 0 THEN
        RAISE EXCEPTION 'lancamento % desbalanceado (linhas=%, diferenca=%)', v_entry, v_count, v_diff USING ERRCODE = 'P0002';
    END IF;
    RETURN NULL;
END $$;

CREATE CONSTRAINT TRIGGER trg_lines_balanced AFTER INSERT ON journal_lines
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION lf_check_entry_balanced();
CREATE CONSTRAINT TRIGGER trg_entry_has_lines AFTER INSERT ON journal_entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION lf_check_entry_balanced();
