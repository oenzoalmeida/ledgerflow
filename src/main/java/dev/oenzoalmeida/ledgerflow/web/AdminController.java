package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.auth.*;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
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
    private final AccountController account;

    public AdminController(OrgAccess access, LedgerReadService read, UserStore users, AuditService audit, JdbcClient jdbc, PasswordEncoder encoder, AccountController account) {
        super(access, read);
        this.users = users; this.audit = audit; this.jdbc = jdbc; this.encoder = encoder; this.account = account;
    }

    /** Administrador da organizacao so mexe em quem e membro e nao e administrador da plataforma. */
    private AppUser managedMember(long org, long uid) {
        users.memberRole(uid, org).orElseThrow(() -> new IllegalArgumentException("a pessoa não faz parte desta organização"));
        var t = users.findById(uid).orElseThrow(() -> new IllegalArgumentException("usuário não encontrado"));
        if (t.platformAdmin()) throw new IllegalArgumentException("contas da plataforma são gerenciadas pela administração da plataforma");
        return t;
    }

    @PostMapping("/app/{org}/equipe/{uid}/nome")
    public String nomeMembro(@AuthenticationPrincipal AppUser u, @PathVariable long org, @PathVariable long uid, @RequestParam String nome, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        try {
            managedMember(org, uid);
            if (nome.isBlank() || nome.trim().length() > 120) throw new IllegalArgumentException("o nome precisa ter de 1 a 120 caracteres");
            users.updateName(uid, nome);
            audit.record(org, u.email(), "EQUIPE_NOME", "membership", uid, Map.of());
            ra.addFlashAttribute("ok", "Nome atualizado.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Não foi possível: " + e.getMessage() + "."); }
        return "redirect:/app/" + org + "/equipe";
    }

    @PostMapping("/app/{org}/equipe/{uid}/redefinir")
    public String redefinirMembro(@AuthenticationPrincipal AppUser u, @PathVariable long org, @PathVariable long uid, jakarta.servlet.http.HttpServletRequest req, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        try {
            var t = managedMember(org, uid);
            ra.addFlashAttribute("link", account.issue(uid, u.id(), req)); ra.addFlashAttribute("linkPara", t.name());
            audit.record(org, u.email(), "SENHA_LINK", "membership", uid, Map.of());
            ra.addFlashAttribute("ok", "Link gerado. Ele vale por 30 minutos, funciona uma vez e não será mostrado de novo.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Não foi possível: " + e.getMessage() + "."); }
        return "redirect:/app/" + org + "/equipe";
    }

    @PostMapping("/plataforma/usuarios/{uid}/redefinir")
    public String redefinirPlataforma(@AuthenticationPrincipal AppUser u, @PathVariable long uid, jakarta.servlet.http.HttpServletRequest req, RedirectAttributes ra) {
        var t = users.findById(uid).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        ra.addFlashAttribute("link", account.issue(uid, u.id(), req)); ra.addFlashAttribute("linkPara", t.name());
        ra.addFlashAttribute("ok", "Link gerado. Ele vale por 30 minutos, funciona uma vez e não será mostrado de novo.");
        return "redirect:/plataforma";
    }

    @PostMapping("/plataforma/usuarios/{uid}")
    public String editarUsuario(@AuthenticationPrincipal AppUser u, @PathVariable long uid, @RequestParam String nome, @RequestParam String email, @RequestParam(required = false) String ativo, RedirectAttributes ra) {
        users.findById(uid).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        try {
            if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") || email.length() > 160) throw new IllegalArgumentException("e-mail inválido");
            if (nome.isBlank() || nome.trim().length() > 120) throw new IllegalArgumentException("o nome precisa ter de 1 a 120 caracteres");
            boolean a = ativo != null;
            if (uid == u.id() && !a) throw new IllegalArgumentException("você não pode desativar a própria conta");
            users.updateProfile(uid, nome, email, a);
            ra.addFlashAttribute("ok", "Usuário atualizado.");
        } catch (DuplicateKeyException e) { ra.addFlashAttribute("erro", "Esse e-mail já está em uso.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Não foi possível: " + e.getMessage() + "."); }
        return "redirect:/plataforma";
    }

    @GetMapping("/app/{org}/equipe")
    public String equipe(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.ADMIN, m, "equipe");
        m.addAttribute("membros", users.members(org).stream().map(x -> new Object[] { x.name(), x.email(), x.role().label(), x.userId(), x.role().name(), x.userId() == u.id() }).toList());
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

    @PostMapping("/app/{org}/equipe/{uid}")
    public String alterar(@AuthenticationPrincipal AppUser u, @PathVariable long org, @PathVariable long uid, @RequestParam String papel, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        try {
            Role novo = Role.valueOf(papel);
            Role atual = users.memberRole(uid, org).orElseThrow(() -> new IllegalArgumentException("a pessoa não faz parte desta organização"));
            if (atual == Role.ORG_ADMIN && novo != Role.ORG_ADMIN && users.countAdmins(org) <= 1) throw new IllegalArgumentException("a organização precisa manter ao menos um administrador");
            users.setMembership(uid, org, novo);
            audit.record(org, u.email(), "EQUIPE_PAPEL", "membership", uid, Map.of("papel", novo.name()));
            ra.addFlashAttribute("ok", "Papel atualizado.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Não foi possível: " + e.getMessage()); }
        return "redirect:/app/" + org + "/equipe";
    }

    @PostMapping("/app/{org}/equipe/{uid}/remover")
    public String remover(@AuthenticationPrincipal AppUser u, @PathVariable long org, @PathVariable long uid, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        try {
            Role atual = users.memberRole(uid, org).orElseThrow(() -> new IllegalArgumentException("a pessoa não faz parte desta organização"));
            if (atual == Role.ORG_ADMIN && users.countAdmins(org) <= 1) throw new IllegalArgumentException("a organização precisa manter ao menos um administrador");
            users.removeMembership(uid, org);
            audit.record(org, u.email(), "EQUIPE_REMOVER", "membership", uid, Map.of());
            ra.addFlashAttribute("ok", "Acesso removido.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Não foi possível: " + e.getMessage()); }
        return "redirect:/app/" + org + "/equipe";
    }

    @GetMapping("/plataforma")
    public String plataforma(@AuthenticationPrincipal AppUser u, Model m) {
        m.addAttribute("usuario", u.name());
        m.addAttribute("orgs", jdbc.sql("SELECT o.id, o.name, (SELECT count(*) FROM memberships m WHERE m.organization_id=o.id) FROM organizations o ORDER BY o.name").query((rs, n) -> new Object[] { rs.getLong(1), rs.getString(2), rs.getLong(3) }).list());
        m.addAttribute("usuarios", jdbc.sql("SELECT u.email, u.name, u.platform_admin, (SELECT count(*) FROM memberships m WHERE m.user_id=u.id), u.id, u.active FROM app_users u ORDER BY u.name").query((rs, n) -> new Object[] { rs.getString(1), rs.getString(2), rs.getBoolean(3), rs.getLong(4), rs.getLong(5), rs.getBoolean(6) }).list());
        m.addAttribute("papeis", java.util.Arrays.stream(Role.values()).map(r -> new Object[] { r.name(), r.label() }).toList());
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
