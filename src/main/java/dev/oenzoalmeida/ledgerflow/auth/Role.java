package dev.oenzoalmeida.ledgerflow.auth;

/** Papeis por organizacao. O administrador da plataforma e um marcador global em app_users. */
public enum Role {
    ORG_ADMIN, ANALYST, AUDITOR;

    public boolean allows(Perm p) {
        return switch (p) {
            case READ -> true;
            case WRITE -> this == ORG_ADMIN || this == ANALYST;
            case ADMIN -> this == ORG_ADMIN;
        };
    }

    public String label() {
        return switch (this) {
            case ORG_ADMIN -> "Administrador da organização";
            case ANALYST -> "Analista";
            case AUDITOR -> "Auditor (somente leitura)";
        };
    }
}
