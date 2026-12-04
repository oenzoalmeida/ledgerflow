package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.auth.*;
import dev.oenzoalmeida.ledgerflow.config.LoginAttempts;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Conta do proprio usuario, troca de senha e redefinicao sem servico pago: o administrador gera um link de uso unico
 * (30 minutos, so o hash fica guardado) e entrega por um canal que ele escolhe. Nao ha envio de e-mail.
 */
@Controller
public class AccountController {
    static final int MIN_PASSWORD = 12;
    static final Duration RESET_TTL = Duration.ofMinutes(30);
    private static final SecureRandom RNG = new SecureRandom();
    private final UserStore users; private final PasswordEncoder encoder; private final AuditService audit; private final LoginAttempts attempts; private final dev.oenzoalmeida.ledgerflow.config.ClientIp clientIp;

    public AccountController(UserStore users, PasswordEncoder encoder, AuditService audit, LoginAttempts attempts, dev.oenzoalmeida.ledgerflow.config.ClientIp clientIp) {
        this.clientIp = clientIp;
        this.users = users; this.encoder = encoder; this.audit = audit; this.attempts = attempts;
    }

    static String newToken() { byte[] b = new byte[32]; RNG.nextBytes(b); return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static String hash(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static void checkNew(String senha, String confirma) {
        if (senha == null || senha.length() < MIN_PASSWORD) throw new IllegalArgumentException("a nova senha precisa ter ao menos " + MIN_PASSWORD + " caracteres");
        if (senha.length() > 200) throw new IllegalArgumentException("a nova senha é longa demais");
        if (!senha.equals(confirma)) throw new IllegalArgumentException("a confirmação não é igual à nova senha");
    }

    @GetMapping("/conta")
    public String conta(@AuthenticationPrincipal AppUser u, Model m) {
        m.addAttribute("usuario", u.name()); m.addAttribute("email", u.email()); m.addAttribute("minSenha", MIN_PASSWORD);
        return "ledgerflow/conta";
    }

    @PostMapping("/conta/senha")
    public String trocarSenha(@AuthenticationPrincipal AppUser u, @RequestParam String atual, @RequestParam String nova, @RequestParam String confirma, HttpServletRequest req, RedirectAttributes ra) {
        try {
            var fresh = users.findById(u.id()).orElseThrow(() -> new IllegalArgumentException("usuário não encontrado"));
            if (!encoder.matches(atual, fresh.passwordHash())) throw new IllegalArgumentException("a senha atual está incorreta");
            checkNew(nova, confirma);
            users.updatePassword(u.id(), encoder.encode(nova));
            // todas as sessoes abertas (inclusive esta) deixam de valer; o filtro de sessao tambem as derruba
            var sess = req.getSession(false);
            if (sess != null) sess.invalidate();
            return "redirect:/login?senhaAlterada";
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Não foi possível trocar a senha: " + e.getMessage() + "."); }
        return "redirect:/conta";
    }

    @PostMapping("/conta/nome")
    public String nome(@AuthenticationPrincipal AppUser u, @RequestParam String nome, RedirectAttributes ra) {
        if (nome.isBlank() || nome.trim().length() > 120) { ra.addFlashAttribute("erro", "O nome precisa ter de 1 a 120 caracteres."); return "redirect:/conta"; }
        users.updateName(u.id(), nome);
        ra.addFlashAttribute("ok", "Nome atualizado. Ele aparece no menu na próxima vez que você entrar.");
        return "redirect:/conta";
    }

    // ---- pagina publica: usa o link gerado por um administrador ----
    @GetMapping("/redefinir-senha")
    public String redefinir(@RequestParam(required = false) String token, Model m, HttpServletRequest req) {
        boolean ok = token != null && !token.isBlank() && users.resetOwner(hash(token)).isPresent();
        m.addAttribute("token", ok ? token : ""); m.addAttribute("valido", ok); m.addAttribute("minSenha", MIN_PASSWORD);
        return "ledgerflow/redefinir-senha";
    }

    @PostMapping("/redefinir-senha")
    public String redefinirPost(@RequestParam String token, @RequestParam String nova, @RequestParam String confirma, HttpServletRequest req, Model m) {
        String key = LoginAttempts.key(clientIp.resolve(req), "redefinir");
        m.addAttribute("minSenha", MIN_PASSWORD); m.addAttribute("token", token); m.addAttribute("valido", true);
        if (attempts.blocked(key)) { m.addAttribute("erro", "Muitas tentativas seguidas. Aguarde alguns minutos."); m.addAttribute("valido", false); return "ledgerflow/redefinir-senha"; }
        try { checkNew(nova, confirma); }
        catch (IllegalArgumentException e) { m.addAttribute("erro", "Não foi possível: " + e.getMessage() + "."); return "ledgerflow/redefinir-senha"; }
        var uid = users.consumeReset(hash(token));
        if (uid.isEmpty()) { attempts.fail(key); m.addAttribute("valido", false); m.addAttribute("token", ""); return "ledgerflow/redefinir-senha"; }
        users.updatePassword(uid.get(), encoder.encode(nova));
        attempts.clear(key);
        return "redirect:/login?senhaAlterada";
    }

    /** Usado pelos controladores de administracao. Devolve o link completo, que so e mostrado uma vez. */
    String issue(long targetId, long adminId, HttpServletRequest req) {
        String t = newToken();
        users.issueReset(targetId, adminId, hash(t), RESET_TTL);
        String origin = req.getScheme() + "://" + req.getServerName() + ((req.getServerPort() == 80 || req.getServerPort() == 443) ? "" : ":" + req.getServerPort());
        return origin + "/redefinir-senha?token=" + t;
    }
}
