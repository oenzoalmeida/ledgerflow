-- Rodada 4: fecha a corrida entre lancar numa conta e inativa-la.
-- O gatilho passa a travar a linha da conta (FOR SHARE) ate o fim da transacao do lancamento. Quem inativa
-- (SELECT ... FOR UPDATE, depois confere o saldo) espera o lancamento terminar e ve o saldo ja atualizado.
CREATE OR REPLACE FUNCTION lf_check_account_active() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE v_active BOOLEAN; v_reversal BIGINT;
BEGIN
    SELECT active INTO v_active FROM accounts WHERE organization_id = NEW.organization_id AND id = NEW.account_id FOR SHARE;
    IF v_active IS NOT NULL AND NOT v_active THEN
        SELECT reversal_of_id INTO v_reversal FROM journal_entries WHERE organization_id = NEW.organization_id AND id = NEW.entry_id;
        IF v_reversal IS NULL THEN
            RAISE EXCEPTION 'conta inativa: novos lancamentos nao sao permitidos' USING ERRCODE = 'P0003';
        END IF;
    END IF;
    RETURN NEW;
END $$;
