-- Endurecimento da fila: impressao digital do pedido (conflito de idempotencia), orcamento de tentativas,
-- historico de tentativas preservado e retencao do arquivo importado.
ALTER TABLE jobs ADD COLUMN request_hash CHAR(64);
ALTER TABLE jobs ADD COLUMN attempt_budget INT NOT NULL DEFAULT 3;
ALTER TABLE jobs ADD COLUMN manual_retries INT NOT NULL DEFAULT 0;
ALTER TABLE jobs ADD COLUMN payload_purged_at TIMESTAMPTZ;
UPDATE jobs SET attempt_budget = LEAST(10, GREATEST(1, max_attempts));
ALTER TABLE jobs DROP CONSTRAINT jobs_max_attempts_check;
-- max_attempts passa a ser o total acumulado permitido (tentativas ja feitas + orcamento de cada retentativa manual).
ALTER TABLE jobs ADD CONSTRAINT jobs_max_attempts_check CHECK (max_attempts BETWEEN 1 AND 1000);
ALTER TABLE jobs ADD CONSTRAINT jobs_attempt_budget_check CHECK (attempt_budget BETWEEN 1 AND 10);
ALTER TABLE jobs ADD CONSTRAINT jobs_attempts_within_limit CHECK (attempts <= max_attempts);

-- O historico de tentativas nao pode ser apagado (somente o desfecho da tentativa em curso pode ser atualizado).
CREATE FUNCTION lf_forbid_attempt_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'historico de tentativas e imutavel: exclusao em job_attempts nao e permitida' USING ERRCODE = 'P0001';
END $$;
CREATE TRIGGER trg_job_attempts_nodelete BEFORE DELETE ON job_attempts FOR EACH ROW EXECUTE FUNCTION lf_forbid_attempt_delete();

CREATE FUNCTION lf_job_attempt_frozen() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.outcome <> 'RUNNING' THEN
        RAISE EXCEPTION 'tentativa ja encerrada nao pode ser alterada' USING ERRCODE = 'P0001';
    END IF;
    IF NEW.job_id <> OLD.job_id OR NEW.attempt <> OLD.attempt OR NEW.worker <> OLD.worker OR NEW.started_at <> OLD.started_at THEN
        RAISE EXCEPTION 'identidade da tentativa e imutavel' USING ERRCODE = 'P0001';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_job_attempts_frozen BEFORE UPDATE ON job_attempts FOR EACH ROW EXECUTE FUNCTION lf_job_attempt_frozen();
