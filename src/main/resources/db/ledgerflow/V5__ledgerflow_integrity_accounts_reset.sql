-- Rodada 3: integridade contabil reforcada no banco, inativacao de contas e redefinicao de senha de uso unico.

-- 1) Inativacao de contas: preserva historico; impede NOVOS lancamentos (estornos de lancamentos antigos continuam permitidos).
ALTER TABLE accounts ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE accounts ADD COLUMN inactivated_at TIMESTAMPTZ;
ALTER TABLE accounts ADD CONSTRAINT accounts_inactive_has_date CHECK (active OR inactivated_at IS NOT NULL);

CREATE FUNCTION lf_check_account_active() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE v_active BOOLEAN; v_reversal BIGINT;
BEGIN
    SELECT active INTO v_active FROM accounts WHERE organization_id = NEW.organization_id AND id = NEW.account_id;
    IF v_active IS NOT NULL AND NOT v_active THEN
        SELECT reversal_of_id INTO v_reversal FROM journal_entries WHERE organization_id = NEW.organization_id AND id = NEW.entry_id;
        IF v_reversal IS NULL THEN
            RAISE EXCEPTION 'conta inativa: novos lancamentos nao sao permitidos' USING ERRCODE = 'P0003';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_lines_account_active BEFORE INSERT ON journal_lines FOR EACH ROW EXECUTE FUNCTION lf_check_account_active();

-- 2) Estornos: nao se estorna um estorno, a data nao e anterior a do original e as linhas sao o espelho exato.
CREATE FUNCTION lf_check_reversal_rules() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE v_orig_date DATE; v_orig_rev BIGINT;
BEGIN
    IF NEW.reversal_of_id IS NULL THEN RETURN NEW; END IF;
    SELECT posted_on, reversal_of_id INTO v_orig_date, v_orig_rev FROM journal_entries WHERE organization_id = NEW.organization_id AND id = NEW.reversal_of_id;
    IF v_orig_rev IS NOT NULL THEN RAISE EXCEPTION 'um estorno nao pode ser estornado' USING ERRCODE = 'P0004'; END IF;
    IF NEW.posted_on < v_orig_date THEN RAISE EXCEPTION 'estorno com data anterior a do lancamento original' USING ERRCODE = 'P0004'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_entries_reversal_rules BEFORE INSERT ON journal_entries FOR EACH ROW EXECUTE FUNCTION lf_check_reversal_rules();

CREATE FUNCTION lf_check_reversal_mirror() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.reversal_of_id IS NULL THEN RETURN NULL; END IF;
    IF EXISTS (
        SELECT 1 FROM
          (SELECT account_id, SUM(CASE side WHEN 'D' THEN amount ELSE -amount END) n FROM journal_lines WHERE organization_id = NEW.organization_id AND entry_id = NEW.id GROUP BY account_id) r
          FULL JOIN
          (SELECT account_id, SUM(CASE side WHEN 'D' THEN -amount ELSE amount END) n FROM journal_lines WHERE organization_id = NEW.organization_id AND entry_id = NEW.reversal_of_id GROUP BY account_id) o
          USING (account_id)
        WHERE COALESCE(r.n, 0) <> COALESCE(o.n, 0)) THEN
        RAISE EXCEPTION 'estorno deve ser o espelho exato do lancamento original' USING ERRCODE = 'P0004';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_entries_reversal_mirror AFTER INSERT ON journal_entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION lf_check_reversal_mirror();

-- 3) Datas plausiveis e valores limitados (NUMERIC(19,2) ja fixa a precisao em centavos).
ALTER TABLE journal_entries ADD CONSTRAINT journal_entries_date_range CHECK (posted_on BETWEEN DATE '2000-01-01' AND DATE '2100-12-31');
ALTER TABLE journal_lines ADD CONSTRAINT journal_lines_amount_range CHECK (amount < 10000000000000.00);
ALTER TABLE bank_transactions ADD CONSTRAINT bank_transactions_amount_range CHECK (abs(amount) < 10000000000000.00);

-- 4) Conciliacao: o banco so aceita par cujo valor bate com o efeito liquido do lancamento nas contas bancarias.
CREATE FUNCTION lf_check_match_amounts() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE v_bank NUMERIC(19,2); v_entry NUMERIC(19,2);
BEGIN
    SELECT amount INTO v_bank FROM bank_transactions WHERE organization_id = NEW.organization_id AND id = NEW.bank_transaction_id;
    -- referencia inexistente nesta organizacao: deixa a chave estrangeira recusar (404 na aplicacao)
    IF v_bank IS NULL OR NOT EXISTS (SELECT 1 FROM journal_entries WHERE organization_id = NEW.organization_id AND id = NEW.journal_entry_id) THEN RETURN NEW; END IF;
    SELECT COALESCE(SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END), 0) INTO v_entry
      FROM journal_lines l JOIN accounts a ON a.organization_id = l.organization_id AND a.id = l.account_id AND a.bank_account
     WHERE l.organization_id = NEW.organization_id AND l.entry_id = NEW.journal_entry_id;
    IF v_bank <> v_entry THEN
        RAISE EXCEPTION 'conciliacao com valores diferentes (banco %, lancamento %)', v_bank, v_entry USING ERRCODE = 'P0006';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_matches_amounts BEFORE INSERT ON reconciliation_matches FOR EACH ROW EXECUTE FUNCTION lf_check_match_amounts();

-- 5) Redefinicao de senha sem servico externo: link de uso unico emitido por um administrador (somente o hash fica guardado).
CREATE TABLE password_resets (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES app_users(id),
    token_hash  CHAR(64)    NOT NULL UNIQUE,
    created_by  BIGINT      NOT NULL REFERENCES app_users(id),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    CHECK (expires_at > created_at)
);
CREATE INDEX ix_password_resets_user ON password_resets (user_id);
ALTER TABLE app_users ADD COLUMN password_changed_at TIMESTAMPTZ;
