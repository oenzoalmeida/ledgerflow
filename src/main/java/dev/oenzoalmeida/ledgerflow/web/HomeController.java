package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.auth.AppUser;
import dev.oenzoalmeida.ledgerflow.auth.UserStore;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {
    private final UserStore users;
    public HomeController(UserStore users) { this.users = users; }

    @GetMapping("/login")
    public String login(@org.springframework.web.bind.annotation.RequestParam(required = false) String erro, Model m) { m.addAttribute("erroLogin", erro != null ? "true" : "false"); return "ledgerflow/login"; }

    @GetMapping("/erro-acesso")
    public String denied() { return "ledgerflow/acesso-negado"; }

    @GetMapping("/")
    public String home(@AuthenticationPrincipal AppUser user, Model m) {
        var orgs = users.orgsOf(user.id());
        if (orgs.size() == 1) return "redirect:/app/" + orgs.get(0).orgId() + "/painel";
        if (orgs.isEmpty() && user.platformAdmin()) return "redirect:/plataforma";
        m.addAttribute("usuario", user.name());
        m.addAttribute("orgs", orgs.stream().map(o -> new Object[] { o.orgId(), o.orgName(), o.role().label() }).toList());
        m.addAttribute("platformAdmin", user.platformAdmin());
        return "ledgerflow/organizacoes";
    }
}
