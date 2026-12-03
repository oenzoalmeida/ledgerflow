-- Usuarios, papeis por organizacao e marcacao de contas bancarias.
CREATE TABLE app_users (
    id             BIGSERIAL PRIMARY KEY,
    email          VARCHAR(160) NOT NULL,
    name           VARCHAR(120) NOT NULL,
    password_hash  VARCHAR(100) NOT NULL,
    active         BOOLEAN      NOT NULL DEFAULT TRUE,
    platform_admin BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_app_users_email ON app_users (lower(email));

CREATE TABLE memberships (
    user_id         BIGINT      NOT NULL REFERENCES app_users(id),
    organization_id BIGINT      NOT NULL REFERENCES organizations(id),
    role            VARCHAR(10) NOT NULL CHECK (role IN ('ORG_ADMIN','ANALYST','AUDITOR')),
    PRIMARY KEY (user_id, organization_id)
);
CREATE INDEX ix_memberships_org ON memberships (organization_id);

ALTER TABLE accounts ADD COLUMN bank_account BOOLEAN NOT NULL DEFAULT FALSE;
