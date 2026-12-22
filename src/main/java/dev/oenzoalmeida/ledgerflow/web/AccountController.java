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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Conta do proprio usuario, troca de senha e redefinicao.
 *
 * Auditoria v4 (itens 02 e 10): a redefinicao e exclusiva do titular. Administradores (de organizacao
 * ou de plataforma) nao recebem mais link nem token de outros usuarios: os endpoints administrativos
 * foram removidos. O titular gera o proprio link ja autenticado (mostrado uma unica vez) ou registra
 * um pedido publico em /esqueci-senha e conclui depois de entrar. A origem do link vem da configuracao
 * ledgerflow.base-url (ou e relativa), nunca do cabecalho Host da requisicao.
 */
@Controller
public class AccountController {
    static final int MIN_PASSWORD = 12;
    static final Duration RESET_TTL = Duration.ofMinutes(30);
    private static final SecureRandom RNG = new SecureRandom();
    private final UserStore users; private final PasswordEncoder encoder; private final AuditService audit; private final LoginAttempts attempts; private final dev.oenzoalmeida.ledgerflow.config.ClientIp clientIp;
    private final String baseUrl;
    private final dev.oenzoalmeida.ledgerflow.config.ResetMailer mailer;

    public AccountController(UserStore users, PasswordEncoder encoder, AuditService audit, LoginAttempts attempts, dev.oenzoalmeida.ledgerflow.config.ClientIp clientIp,
                             dev.oenzoalmeida.ledgerflow.config.ResetMailer mailer,
                             @Value("${ledgerflow.base-url:}") String baseUrl) {
        this.clientIp = clientIp; this.mailer = mailer;
        this.users = users; this.encoder = encoder; this.audit = audit; this.attempts = attempts;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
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

    /** Link com origem fixa de configuracao; sem configuracao, relativo (mesma origem). Nunca usa o Host da requisicao. */
    private String linkFor(String token) {
        String path = "/redefinir-senha?token=" + token;
        if (baseUrl.isEmpty()) return path;
        String b = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return b + path;
    }

    @GetMapping("/conta")
    public String conta(@AuthenticationPrincipal AppUser u, Model m) {
        m.addAttribute("usuario", u.name()); m.addAttribute("email", u.email()); m.addAttribute("minSenha", MIN_PASSWORD);
        m.addAttribute("pedidoRedefinicao", users.lastResetRequest(u.id()).orElse(null));
        m.addAttribute("convitesPendentes", users.pendingInvitesForUser(u.id()).size());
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

    /**
     * Redefinicao exclusiva do titular: o proprio usuario, ja autenticado, gera o link de uso unico
     * (30 minutos, so o hash fica guardado). Nenhum administrador recebe link ou token de outra pessoa.
     */
    @PostMapping("/conta/redefinir-link")
    public String redefinirLink(@AuthenticationPrincipal AppUser u, HttpServletRequest req, RedirectAttributes ra) {
        String key = LoginAttempts.key(clientIp.resolve(req), "autoredefinir-" + u.id());
        if (attempts.blocked(key)) { ra.addFlashAttribute("erro", "Muitas tentativas seguidas. Aguarde alguns minutos."); return "redirect:/conta"; }
        String t = newToken();
        users.issueReset(u.id(), u.id(), hash(t), RESET_TTL);
        ra.addFlashAttribute("link", linkFor(t));
        ra.addFlashAttribute("ok", "Link gerado. Ele vale por 30 minutos, funciona uma vez e não será mostrado de novo.");
        return "redirect:/conta";
    }

    /** Pedido publico ("esqueci a senha"): registra a intencao do titular; o link so e gerado depois, autenticado. */
    @GetMapping("/esqueci-senha")
    public String esqueci(Model m) { m.addAttribute("emailAtivo", mailer.enabled()); return "ledgerflow/esqueci-senha"; }

    @PostMapping("/esqueci-senha")
    public String esqueciPost(@RequestParam String email, HttpServletRequest req, Model m) {
        String key = LoginAttempts.key(clientIp.resolve(req), "esqueci");
        boolean porEmail = mailer.enabled();
        if (!attempts.blocked(key)) {
            attempts.fail(key);
            users.find(email.trim()).ifPresent(user -> {
                if (!porEmail) { users.recordResetRequest(user.id(), hash(clientIp.resolve(req))); return; }
                // limite por conta: um terceiro nao consegue encher a caixa de outra pessoa
                String ukey = "esqueci-conta-" + user.id();
                if (!user.active() || !dev.oenzoalmeida.ledgerflow.config.ResetMailer.deliverable(user.email()) || attempts.blocked(ukey)) return;
                attempts.fail(ukey);
                String t = newToken();
                users.issueReset(user.id(), user.id(), hash(t), RESET_TTL);
                mailer.sendResetAsync(user.email(), linkFor(t));
            });
        }
        // resposta generica, igual exista ou nao a conta: nao revela cadastro
        m.addAttribute("emailAtivo", porEmail);
        m.addAttribute("ok", porEmail
                ? "Se o e-mail estiver cadastrado, enviamos um link para redefinir a senha. Ele vale por 30 minutos e funciona uma vez. Confira também o spam."
                : "Se o e-mail estiver cadastrado, o pedido foi registrado. Entre com sua senha atual e conclua a redefinição na página Minha conta.");
        return "ledgerflow/esqueci-senha";
    }

    // ---- pagina publica: usa o link gerado pelo proprio titular ----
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
        String tokenHash = hash(token);
        // Evita bcrypt para links inválidos; a escrita repete a validação sob transação.
        if (users.resetOwner(tokenHash).isEmpty() || !users.resetPassword(tokenHash, encoder.encode(nova))) {
            attempts.fail(key);
            m.addAttribute("valido", false); m.addAttribute("token", "");
            return "ledgerflow/redefinir-senha";
        }
        attempts.clear(key);
        return "redirect:/login?senhaAlterada";
    }
}
