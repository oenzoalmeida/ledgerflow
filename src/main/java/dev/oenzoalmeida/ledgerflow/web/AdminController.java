package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.auth.*;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Equipe da organizacao (administrador da organizacao) e painel da plataforma (administrador da plataforma). */
@Controller
public class AdminController extends OrgController {
    private final UserStore users;
    private final AuditService audit;
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;

    public AdminController(OrgAccess access, LedgerReadService read, UserStore users, AuditService audit, JdbcClient jdbc, PasswordEncoder encoder) {
        super(access, read);
        this.users = users; this.audit = audit; this.jdbc = jdbc; this.encoder = encoder;
    }

    @GetMapping("/app/{org}/equipe")
    public String equipe(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.ADMIN, m, "equipe");
        m.addAttribute("membros", users.members(org).stream().map(x -> new Object[] { x.name(), x.email(), x.role().label() }).toList());
        m.addAttribute("papeis", java.util.Arrays.stream(Role.values()).map(r -> new Object[] { r.name(), r.label() }).toList());
        return "ledgerflow/equipe";
    }

    /** Vincula um usuario que ja existe (criado pela plataforma) a esta organizacao. */
    @PostMapping("/app/{org}/equipe")
    public String adicionar(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam String email, @RequestParam String papel, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        try {
            var target = users.find(email).orElseThrow(() -> new IllegalArgumentException("usuario nao encontrado; peca ao administrador da plataforma para cria-lo"));
            Role r = Role.valueOf(papel);
            users.setMembership(target.id(), org, r);
            audit.record(org, u.email(), "EQUIPE_PAPEL", "membership", target.id(), Map.of("usuario", target.email(), "papel", r.name()));
            ra.addFlashAttribute("ok", "Papel definido.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Não foi possível: " + e.getMessage()); }
        return "redirect:/app/" + org + "/equipe";
    }

    @GetMapping("/plataforma")
    public String plataforma(@AuthenticationPrincipal AppUser u, Model m) {
        m.addAttribute("usuario", u.name());
        m.addAttribute("orgs", jdbc.sql("SELECT id, name FROM organizations ORDER BY name").query((rs, n) -> new Object[] { rs.getLong(1), rs.getString(2) }).list());
        return "ledgerflow/plataforma";
    }

    @PostMapping("/plataforma/organizacoes")
    public String criarOrg(@RequestParam String nome, RedirectAttributes ra) {
        String n = nome.trim();
        if (n.isEmpty() || n.length() > 120) { ra.addFlashAttribute("erro", "Nome de 1 a 120 caracteres."); return "redirect:/plataforma"; }
        try {
            jdbc.sql("INSERT INTO organizations(name) VALUES (:n)").param("n", n).update();
            ra.addFlashAttribute("ok", "Organização criada.");
        } catch (DuplicateKeyException e) { ra.addFlashAttribute("erro", "Já existe organização com esse nome."); }
        return "redirect:/plataforma";
    }

    @PostMapping("/plataforma/usuarios")
    public String criarUsuario(@RequestParam String email, @RequestParam String nome, @RequestParam String senha, @RequestParam(required = false) Long organizacao,
                               @RequestParam(required = false) String papel, RedirectAttributes ra) {
        try {
            if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") || email.length() > 160) throw new IllegalArgumentException("e-mail invalido");
            if (nome.isBlank() || nome.length() > 120) throw new IllegalArgumentException("nome de 1 a 120 caracteres");
            if (senha.length() < 12) throw new IllegalArgumentException("senha com no minimo 12 caracteres");
            long id = users.create(email, nome, encoder.encode(senha), false);
            if (organizacao != null && papel != null && !papel.isBlank()) users.setMembership(id, organizacao, Role.valueOf(papel));
            ra.addFlashAttribute("ok", "Usuário criado.");
        } catch (DuplicateKeyException e) { ra.addFlashAttribute("erro", "Esse e-mail já está cadastrado.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Não foi possível: " + e.getMessage()); }
        return "redirect:/plataforma";
    }
}
