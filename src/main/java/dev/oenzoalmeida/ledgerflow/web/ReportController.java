package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.auth.*;
import dev.oenzoalmeida.ledgerflow.reporting.CsvSafe;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
@RequestMapping("/app/{org}")
public class ReportController extends OrgController {
    private final AuditService audit;
    private final Queries q;
    public ReportController(OrgAccess access, LedgerReadService read, AuditService audit, Queries q) { super(access, read); this.audit = audit; this.q = q; }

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

    @GetMapping("/relatorios/razao-conta")
    public String razaoConta(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) Long conta, @RequestParam(required = false) String de, @RequestParam(required = false) String ate, Model m) {
        ctx(u, org, Perm.READ, m, "relatorios");
        var contas = q.accounts(org);
        m.addAttribute("contasOpc", contas.stream().map(a -> new Object[] { a.id(), a.code() + " " + a.name() }).toList());
        m.addAttribute("conta", conta); m.addAttribute("de", de); m.addAttribute("ate", ate);
        if (conta != null && contas.stream().anyMatch(a -> a.id() == conta)) {
            var mov = q.ledgerOf(org, conta, LedgerController.date(de), LedgerController.date(ate));
            m.addAttribute("mov", mov.stream().map(x -> new Object[] { String.format("%02d/%02d/%d", x.on().getDayOfMonth(), x.on().getMonthValue(), x.on().getYear()), x.description(), "D".equals(x.side()) ? Brl.format(x.amount()) : "", "C".equals(x.side()) ? Brl.format(x.amount()) : "", Brl.format(x.running()) }).toList());
            m.addAttribute("limite", mov.size() >= 2000);
        }
        return "ledgerflow/razao-conta";
    }

    @GetMapping(value = "/relatorios/razao-conta.csv", produces = "text/csv")
    public ResponseEntity<byte[]> razaoContaCsv(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam long conta, @RequestParam(required = false) String de, @RequestParam(required = false) String ate) {
        access.require(u, org, Perm.READ);
        if (q.accounts(org).stream().noneMatch(a -> a.id() == conta)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        StringBuilder sb = new StringBuilder("\uFEFF").append(CsvSafe.row("data", "descricao", "debito", "credito", "saldo_acumulado")).append("\r\n");
        for (var x : q.ledgerOf(org, conta, LedgerController.date(de), LedgerController.date(ate)))
            sb.append(CsvSafe.row(x.on().toString(), x.description(), "D".equals(x.side()) ? x.amount().toString() : "", "C".equals(x.side()) ? x.amount().toString() : "", x.running().toString())).append("\r\n");
        audit.record(org, u.email(), "EXPORTAR", "relatorio", conta, java.util.Map.of("relatorio", "razao-conta"));
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"razao-conta-" + conta + ".csv\"").header("X-Content-Type-Options", "nosniff").body(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/auditoria")
    public String auditoria(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(defaultValue = "1") int pagina, @RequestParam(required = false) String ator,
                            @RequestParam(required = false) String acao, @RequestParam(required = false) String de, @RequestParam(required = false) String ate, Model m) {
        ctx(u, org, Perm.READ, m, "auditoria");
        var pg = q.audit(org, ator, acao, LedgerController.date(de), LedgerController.date(ate), pagina, 25);
        m.addAttribute("eventos", pg.rows().stream().map(e -> new Object[] { e.at(), e.actor(), e.action(), e.entity(), e.details() }).toList());
        m.addAttribute("pg", pg.page()); m.addAttribute("pgs", pg.pages()); m.addAttribute("total", pg.total()); m.addAttribute("paginas", Queries.pageWindow(pg.page(), pg.pages()));
        m.addAttribute("ator", ator); m.addAttribute("acao", acao); m.addAttribute("de", de); m.addAttribute("ate", ate); m.addAttribute("acoes", q.auditActions(org));
        m.addAttribute("filtrado", (ator != null && !ator.isBlank()) || (acao != null && !acao.isBlank()) || (de != null && !de.isBlank()) || (ate != null && !ate.isBlank()));
        return "ledgerflow/auditoria";
    }
}
