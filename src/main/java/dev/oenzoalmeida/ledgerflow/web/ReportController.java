package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.auth.*;
import dev.oenzoalmeida.ledgerflow.reporting.CsvSafe;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
@RequestMapping("/app/{org}")
public class ReportController extends OrgController {
    private final AuditService audit;
    public ReportController(OrgAccess access, LedgerReadService read, AuditService audit) { super(access, read); this.audit = audit; }

    private static LocalDate asOf(String s) {
        try { return s == null || s.isBlank() ? LocalDate.now() : LocalDate.parse(s); } catch (java.time.DateTimeException e) { return LocalDate.now(); }
    }

    @GetMapping("/relatorios")
    public String relatorios(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) String ate, Model m) {
        ctx(u, org, Perm.READ, m, "relatorios");
        LocalDate d = asOf(ate);
        m.addAttribute("ate", d.toString());
        m.addAttribute("contas", read.trialBalance(org, d).stream().map(b -> new Object[] { b.code(), b.name(), LedgerController.tipo(b.type()), Brl.format(b.balance()) }).toList());
        return "ledgerflow/relatorios";
    }

    @GetMapping(value = "/relatorios/balancete.csv", produces = "text/csv")
    public ResponseEntity<byte[]> balanceteCsv(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) String ate) {
        access.require(u, org, Perm.READ);
        LocalDate d = asOf(ate);
        StringBuilder sb = new StringBuilder("\uFEFF").append(CsvSafe.row("codigo", "conta", "tipo", "saldo_devedor_positivo")).append("\r\n");
        for (var b : read.trialBalance(org, d)) sb.append(CsvSafe.row(b.code(), b.name(), b.type(), b.balance().toString())).append("\r\n");
        audit.record(org, u.email(), "EXPORTAR", "relatorio", null, java.util.Map.of("relatorio", "balancete", "ate", d.toString()));
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"balancete-" + d + ".csv\"")
                .header("X-Content-Type-Options", "nosniff").body(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/auditoria")
    public String auditoria(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(defaultValue = "1") int pagina, Model m) {
        ctx(u, org, Perm.READ, m, "auditoria");
        int p = Math.max(1, pagina);
        long total = audit.count(org);
        m.addAttribute("eventos", audit.list(org, p, 25).stream().map(e -> new Object[] { e.at().toLocalDateTime().toString().replace('T', ' ').substring(0, 16), e.actor(), e.action(), e.entity() + (e.entityId() == null ? "" : " #" + e.entityId()), e.details() }).toList());
        m.addAttribute("pg", p); m.addAttribute("pgs", (int) Math.max(1, (total + 24) / 25)); m.addAttribute("total", total);
        return "ledgerflow/auditoria";
    }
}
