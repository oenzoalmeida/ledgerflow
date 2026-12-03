package dev.oenzoalmeida.ledgerflow.auth;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Autorizacao por organizacao. Quem nao e membro recebe 404 (nao revela que a organizacao existe);
 * quem e membro sem permissao suficiente recebe 403. O administrador da plataforma NAO le dados
 * contabeis de uma organizacao da qual nao e membro.
 */
public class OrgAccess {
    private final UserStore users;
    public OrgAccess(UserStore users) { this.users = users; }

    public Role require(AppUser user, long org, Perm perm) {
        Role role = users.roleIn(user.id(), org).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!role.allows(perm)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return role;
    }
}
