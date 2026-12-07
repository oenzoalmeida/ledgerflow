-- Convites com aceite (entrada em organizacao so com consentimento do titular)
-- e pedidos de redefinicao de senha feitos pelo proprio usuario (sem email enviado).
CREATE TABLE org_invites (
    id              BIGSERIAL PRIMARY KEY,
    organization_id BIGINT      NOT NULL REFERENCES organizations(id),
    user_id         BIGINT      NOT NULL REFERENCES app_users(id),
    role            TEXT        NOT NULL,
    invited_by      BIGINT      NOT NULL REFERENCES app_users(id),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    status          TEXT        NOT NULL DEFAULT 'pending',
    decided_at      TIMESTAMPTZ
);
-- Um convite pendente por par (organizacao, usuario).
CREATE UNIQUE INDEX org_invites_pending_uq ON org_invites(organization_id, user_id) WHERE status = 'pending';

-- Pedido publico de redefinicao ("esqueci a senha"): so registra a intencao do titular;
-- o link em si e gerado depois, ja autenticado, e mostrado uma unica vez ao titular.
CREATE TABLE reset_requests (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT      NOT NULL REFERENCES app_users(id),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ip_hash      CHAR(64)    NOT NULL
);
CREATE INDEX reset_requests_user_idx ON reset_requests(user_id, requested_at DESC);
