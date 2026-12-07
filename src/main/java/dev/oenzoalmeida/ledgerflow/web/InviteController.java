package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.auth.AppUser;
import dev.oenzoalmeida.ledgerflow.auth.UserStore;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Convites de organizacao do proprio usuario (auditoria v4, item 02): entrar em uma
 * organizacao exige o aceite do titular. Sem aceite, nenhum vinculo e criado.
 */
@Controller
@RequestMapping("/convites")
public class InviteController {
    private final UserStore users;

    public InviteController(UserStore users) { this.users = users; }

    @GetMapping
    public String lista(@AuthenticationPrincipal AppUser u, Model m) {
        m.addAttribute("convites", users.pendingInvitesForUser(u.id()));
        return "ledgerflow/convites";
    }

    @PostMapping("/{id}/aceitar")
    public String aceitar(@AuthenticationPrincipal AppUser u, @PathVariable long id, RedirectAttributes ra) {
        if (users.acceptInvite(id, u.id())) ra.addFlashAttribute("ok", "Convite aceito. A organização já aparece no seu menu.");
        else ra.addFlashAttribute("erro", "Convite não encontrado ou já decidido.");
        return "redirect:/convites";
    }

    @PostMapping("/{id}/recusar")
    public String recusar(@AuthenticationPrincipal AppUser u, @PathVariable long id, RedirectAttributes ra) {
        if (users.declineInvite(id, u.id())) ra.addFlashAttribute("ok", "Convite recusado.");
        else ra.addFlashAttribute("erro", "Convite não encontrado ou já decidido.");
        return "redirect:/convites";
    }
}
