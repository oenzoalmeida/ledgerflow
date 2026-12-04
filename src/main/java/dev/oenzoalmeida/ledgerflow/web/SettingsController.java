package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.auth.AppUser;
import dev.oenzoalmeida.ledgerflow.auth.OrgAccess;
import dev.oenzoalmeida.ledgerflow.auth.Perm;
import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.reconciliation.ReconciliationService;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Configuracoes da organizacao (somente administrador): nome e parametros da conciliacao. */
@Controller
@RequestMapping("/app/{org}/configuracoes")
public class SettingsController extends OrgController {
    private final ReconciliationService rec;
    private final AuditService audit;
    private final JdbcClient jdbc;
    public SettingsController(OrgAccess access, LedgerReadService read, ReconciliationService rec, AuditService audit, JdbcClient jdbc) {
        super(access, read); this.rec = rec; this.audit = audit; this.jdbc = jdbc;
    }

    private static BigDecimal dec(String s) { return new BigDecimal(s.trim().replace(',', '.')); }

    @GetMapping
    public String ver(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.READ, m, "configuracoes");
        var c = rec.config(org);
        m.addAttribute("janela", c.windowDays());
        var f = java.util.Locale.forLanguageTag("pt-BR");
        m.addAttribute("limiar", String.format(f, "%.2f", c.autoThreshold())); m.addAttribute("minimo", String.format(f, "%.2f", c.minScore())); m.addAttribute("margem", String.format(f, "%.2f", c.margin()));
        return "ledgerflow/configuracoes";
    }

    @PostMapping("/conciliacao")
    public String salvarConciliacao(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam int janela, @RequestParam String limiar, @RequestParam String minimo, @RequestParam String margem, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        try {
            rec.saveConfig(org, u.email(), janela, dec(limiar).doubleValue(), dec(minimo).doubleValue(), dec(margem).doubleValue());
            ra.addFlashAttribute("ok", "Parâmetros de conciliação salvos. Valem para as próximas sugestões.");
        } catch (IllegalArgumentException e) { ra.addFlashAttribute("erro", "Valores inválidos: " + e.getMessage()); }
        return "redirect:/app/" + org + "/configuracoes";
    }

    @PostMapping("/organizacao")
    public String renomear(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam String nome, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        String n = nome.trim();
        if (n.isEmpty() || n.length() > 120) { ra.addFlashAttribute("erro", "O nome precisa ter de 1 a 120 caracteres."); return "redirect:/app/" + org + "/configuracoes"; }
        try {
            jdbc.sql("UPDATE organizations SET name=:n WHERE id=:o").param("n", n).param("o", org).update();
            audit.record(org, u.email(), "RENOMEAR_ORGANIZACAO", "organization", org, Map.of());
            ra.addFlashAttribute("ok", "Nome da organização atualizado.");
        } catch (DuplicateKeyException e) { ra.addFlashAttribute("erro", "Já existe uma organização com esse nome."); }
        return "redirect:/app/" + org + "/configuracoes";
    }
}
