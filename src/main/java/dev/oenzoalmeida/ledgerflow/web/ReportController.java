package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.auth.*;
import dev.oenzoalmeida.ledgerflow.reporting.CsvSafe;
import java.nio.charset.StandardCharsets;
import dev.oenzoalmeida.ledgerflow.money.Money;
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
    private final ReportService reports;
    public ReportController(OrgAccess access, LedgerReadService read, AuditService audit, Queries q, ReportService reports) { super(access, read); this.audit = audit; this.q = q; this.reports = reports; }

    private static final String SEM_MOVIMENTO = "Sem movimento no período";

    /** Periodo comum a tela e ao CSV. Em erro, a tela avisa e usa o periodo completo; o CSV recusa (400). */
    private Period period(String de, String ate, Model m) {
        try { return Period.parse(de, ate); }
        catch (IllegalArgumentException e) { m.addAttribute("erro", "Período inválido: " + e.getMessage() + ". Mostrando todo o período."); return new Period(null, null); }
    }
    private static Period periodStrict(String de, String ate) {
        try { return Period.parse(de, ate); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage()); }
    }
    private static String q(Period p) { return (p.from() == null ? "" : p.from()) + "_" + (p.to() == null ? "" : p.to()); }

    private ResponseEntity<byte[]> csv(StringBuilder sb, String file) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file + ".csv\"")
                .header("X-Content-Type-Options", "nosniff").body(sb.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static String d(String v) { return v == null ? "" : v; }

    private void common(Model m, String de, String ate, Period p) {
        m.addAttribute("de", p.from() == null ? "" : p.from().toString());
        m.addAttribute("ate", p.to() == null ? "" : p.to().toString());
        m.addAttribute("periodo", p.label());
    }

    @GetMapping("/relatorios")
    public String relatorios(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) String de, @RequestParam(required = false) String ate, Model m) {
        ctx(u, org, Perm.READ, m, "relatorios");
        Period p = period(de, ate, m);
        common(m, de, ate, p);
        var rows = reports.trialBalance(org, p.from(), p.toOrToday());
        m.addAttribute("contas", rows.stream().map(b -> new Object[] { b.code(), b.name(), LedgerController.tipo(b.type()), Brl.format(b.opening()), Brl.format(b.debits()), Brl.format(b.credits()), Brl.format(b.closing()) }).toList());
        var td = rows.stream().map(ReportService.TrialRow::debits).reduce(Money.ZERO, Money::plus);
        var tc = rows.stream().map(ReportService.TrialRow::credits).reduce(Money.ZERO, Money::plus);
        m.addAttribute("totDeb", Brl.format(td)); m.addAttribute("totCre", Brl.format(tc));
        m.addAttribute("fecha", td.compareTo(tc) == 0);
        m.addAttribute("aba", "balancete");
        return "ledgerflow/relatorios";
    }

    @GetMapping(value = "/relatorios/balancete.csv", produces = "text/csv")
    public ResponseEntity<byte[]> balanceteCsv(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) String de, @RequestParam(required = false) String ate) {
        access.require(u, org, Perm.READ);
        Period p = periodStrict(de, ate);
        StringBuilder sb = new StringBuilder("\uFEFF").append(CsvSafe.row("codigo", "conta", "tipo", "saldo_anterior", "debitos", "creditos", "saldo_final")).append("\r\n");
        for (var b : reports.trialBalance(org, p.from(), p.toOrToday()))
            sb.append(CsvSafe.row(b.code(), b.name(), b.type(), b.opening().toString(), b.debits().toString(), b.credits().toString(), b.closing().toString())).append("\r\n");
        audit.record(org, u.email(), "EXPORTAR", "relatorio", null, java.util.Map.of("relatorio", "balancete", "periodo", p.label()));
        return csv(sb, "balancete-" + q(p));
    }

    @GetMapping("/relatorios/dre")
    public String dre(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) String de, @RequestParam(required = false) String ate, Model m) {
        ctx(u, org, Perm.READ, m, "relatorios");
        Period p = period(de, ate, m);
        common(m, de, ate, p);
        var r = reports.income(org, p.from(), p.toOrToday());
        m.addAttribute("receitas", r.revenues().stream().map(l -> new Object[] { l.code(), l.name(), Brl.format(l.amount()) }).toList());
        m.addAttribute("despesas", r.expenses().stream().map(l -> new Object[] { l.code(), l.name(), Brl.format(l.amount()) }).toList());
        m.addAttribute("totalReceita", Brl.format(r.totalRevenue())); m.addAttribute("totalDespesa", Brl.format(r.totalExpense()));
        m.addAttribute("resultado", Brl.format(r.result())); m.addAttribute("lucro", r.result().value().signum() >= 0);
        m.addAttribute("aba", "dre");
        return "ledgerflow/dre";
    }

    @GetMapping(value = "/relatorios/dre.csv", produces = "text/csv")
    public ResponseEntity<byte[]> dreCsv(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) String de, @RequestParam(required = false) String ate) {
        access.require(u, org, Perm.READ);
        Period p = periodStrict(de, ate);
        var r = reports.income(org, p.from(), p.toOrToday());
        StringBuilder sb = new StringBuilder("\uFEFF").append(CsvSafe.row("grupo", "codigo", "conta", "valor")).append("\r\n");
        for (var l : r.revenues()) sb.append(CsvSafe.row("Receitas", l.code(), l.name(), l.amount().toString())).append("\r\n");
        sb.append(CsvSafe.row("Total das receitas", "", "", r.totalRevenue().toString())).append("\r\n");
        for (var l : r.expenses()) sb.append(CsvSafe.row("Despesas", l.code(), l.name(), l.amount().toString())).append("\r\n");
        sb.append(CsvSafe.row("Total das despesas", "", "", r.totalExpense().toString())).append("\r\n");
        sb.append(CsvSafe.row("Resultado do período", "", "", r.result().toString())).append("\r\n");
        audit.record(org, u.email(), "EXPORTAR", "relatorio", null, java.util.Map.of("relatorio", "dre", "periodo", p.label()));
        return csv(sb, "dre-" + q(p));
    }

    @GetMapping("/relatorios/balanco")
    public String balanco(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) String ate, Model m) {
        ctx(u, org, Perm.READ, m, "relatorios");
        Period p = period(null, ate, m);
        LocalDate em = p.toOrToday();
        m.addAttribute("ate", p.to() == null ? "" : p.to().toString()); m.addAttribute("em", Fmt.date(em));
        var b = reports.balance(org, em);
        m.addAttribute("ativo", sec(b.assets())); m.addAttribute("passivo", sec(b.liabilities())); m.addAttribute("pl", sec(b.equity()));
        m.addAttribute("resultadoAcum", Brl.format(b.periodResult()));
        m.addAttribute("totalPassivoPl", Brl.format(b.totalLiabEquity()));
        m.addAttribute("diferenca", Brl.format(b.difference())); m.addAttribute("fecha", b.difference().value().signum() == 0);
        m.addAttribute("aba", "balanco");
        return "ledgerflow/balanco";
    }
    private static Object[] sec(ReportService.Section s) {
        return new Object[] { s.title(), s.lines().stream().map(l -> new Object[] { l.code(), l.name(), Brl.format(l.amount()) }).toList(), Brl.format(s.total()) };
    }

    @GetMapping(value = "/relatorios/balanco.csv", produces = "text/csv")
    public ResponseEntity<byte[]> balancoCsv(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) String ate) {
        access.require(u, org, Perm.READ);
        Period p = periodStrict(null, ate);
        var b = reports.balance(org, p.toOrToday());
        StringBuilder sb = new StringBuilder("\uFEFF").append(CsvSafe.row("grupo", "codigo", "conta", "valor")).append("\r\n");
        for (var s : java.util.List.of(b.assets(), b.liabilities(), b.equity())) {
            for (var l : s.lines()) sb.append(CsvSafe.row(s.title(), l.code(), l.name(), l.amount().toString())).append("\r\n");
            if (s == b.equity()) sb.append(CsvSafe.row(s.title(), "", "Resultado acumulado (receitas menos despesas)", b.periodResult().toString())).append("\r\n");
            sb.append(CsvSafe.row("Total " + s.title(), "", "", s.total().toString())).append("\r\n");
        }
        sb.append(CsvSafe.row("Diferença Ativo menos (Passivo + PL)", "", "", b.difference().toString())).append("\r\n");
        audit.record(org, u.email(), "EXPORTAR", "relatorio", null, java.util.Map.of("relatorio", "balanco", "ate", p.toOrToday().toString()));
        return csv(sb, "balanco-" + p.toOrToday());
    }

    @GetMapping("/relatorios/razao-conta")
    public String razaoConta(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(required = false) Long conta, @RequestParam(required = false) String de, @RequestParam(required = false) String ate, Model m) {
        ctx(u, org, Perm.READ, m, "relatorios");
        Period p = period(de, ate, m);
        var contas = q.accounts(org);
        m.addAttribute("contasOpc", contas.stream().map(a -> new Object[] { a.id(), a.code() + " " + a.name() + (a.active() ? "" : " (inativa)") }).toList());
        m.addAttribute("conta", conta); m.addAttribute("de", p.from() == null ? "" : p.from().toString()); m.addAttribute("ate", p.to() == null ? "" : p.to().toString());
        m.addAttribute("aba", "razao");
        if (conta != null && contas.stream().anyMatch(a -> a.id() == conta)) {
            var mov = q.ledgerOf(org, conta, p.from(), p.to());
            m.addAttribute("mov", mov.stream().map(x -> new Object[] { Fmt.date(x.on()), x.description(), "D".equals(x.side()) ? Brl.format(x.amount()) : "", "C".equals(x.side()) ? Brl.format(x.amount()) : "", Brl.format(x.running()) }).toList());
            m.addAttribute("limite", mov.size() >= 2000);
        }
        return "ledgerflow/razao-conta";
    }

    @GetMapping(value = "/relatorios/razao-conta.csv", produces = "text/csv")
    public ResponseEntity<byte[]> razaoContaCsv(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam long conta, @RequestParam(required = false) String de, @RequestParam(required = false) String ate) {
        access.require(u, org, Perm.READ);
        if (q.accounts(org).stream().noneMatch(a -> a.id() == conta)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        Period p = periodStrict(de, ate);
        StringBuilder sb = new StringBuilder("\uFEFF").append(CsvSafe.row("data", "descricao", "debito", "credito", "saldo_acumulado")).append("\r\n");
        for (var x : q.ledgerOf(org, conta, p.from(), p.to()))
            sb.append(CsvSafe.row(x.on().toString(), x.description(), "D".equals(x.side()) ? x.amount().toString() : "", "C".equals(x.side()) ? x.amount().toString() : "", x.running().toString())).append("\r\n");
        audit.record(org, u.email(), "EXPORTAR", "relatorio", conta, java.util.Map.of("relatorio", "razao-conta", "periodo", p.label()));
        return csv(sb, "razao-conta-" + conta + "-" + q(p));
    }

    @GetMapping("/auditoria")
    public String auditoria(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(defaultValue = "1") int pagina, @RequestParam(required = false) String ator,
                            @RequestParam(required = false) String acao, @RequestParam(required = false) String de, @RequestParam(required = false) String ate, Model m) {
        ctx(u, org, Perm.READ, m, "auditoria");
        var pg = q.audit(org, ator, acao, LedgerController.date(de), LedgerController.date(ate), pagina, 25);
        m.addAttribute("eventos", pg.rows().stream().map(e -> new Object[] { e.at(), e.actor(), AuditLabels.action(e.action()), AuditLabels.entity(e.entity()), AuditLabels.details(e.details()) }).toList());
        m.addAttribute("pg", pg.page()); m.addAttribute("pgs", pg.pages()); m.addAttribute("total", pg.total()); m.addAttribute("paginas", Queries.pageWindow(pg.page(), pg.pages()));
        m.addAttribute("ator", ator); m.addAttribute("acao", acao); m.addAttribute("de", de); m.addAttribute("ate", ate); m.addAttribute("acoes", q.auditActions(org).stream().map(a -> new String[] { a, AuditLabels.action(a) }).toList());
        m.addAttribute("filtrado", (ator != null && !ator.isBlank()) || (acao != null && !acao.isBlank()) || (de != null && !de.isBlank()) || (ate != null && !ate.isBlank()));
        return "ledgerflow/auditoria";
    }
}
