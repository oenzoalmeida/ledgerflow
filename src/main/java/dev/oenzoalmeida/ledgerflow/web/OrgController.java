package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.auth.*;
import org.springframework.http.HttpStatus;
import org.springframework.ui.Model;
import org.springframework.web.server.ResponseStatusException;

/** Base das telas por organizacao: autoriza e preenche o contexto comum do layout. */
abstract class OrgController {
    protected final OrgAccess access;
    protected final LedgerReadService read;
    OrgController(OrgAccess access, LedgerReadService read) { this.access = access; this.read = read; }

    protected Role ctx(AppUser u, long org, Perm perm, Model m, String pagina) {
        Role r = access.require(u, org, perm);
        String name = read.organizationName(org);
        if (name == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        m.addAttribute("org", org);
        m.addAttribute("orgName", name);
        m.addAttribute("pagina", pagina);
        m.addAttribute("podeEscrever", r.allows(Perm.WRITE));
        m.addAttribute("podeAdmin", r.allows(Perm.ADMIN));
        m.addAttribute("papel", r.label());
        m.addAttribute("usuario", u.name());
        m.addAttribute("platformAdmin", u.platformAdmin());
        m.addAttribute("multiOrg", read.membershipCount(u.id()) > 1);
        return r;
    }
}
