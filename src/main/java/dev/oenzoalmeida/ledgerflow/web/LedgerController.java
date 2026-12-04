package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.auth.*;
import dev.oenzoalmeida.ledgerflow.imports.StatementParser;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerException;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Line;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Side;
import dev.oenzoalmeida.ledgerflow.money.Money;
import java.time.LocalDate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Painel, razao e lancamentos. Toda rota leva a organizacao e passa por OrgAccess. */
@Controller
@RequestMapping("/app/{org}")
public class LedgerController extends OrgController {
    private final LedgerService ledger;
    private final AuditService audit;

    private final DashboardService dash;
    private final Queries q;

    public LedgerController(OrgAccess access, LedgerReadService read, LedgerService ledger, AuditService audit, DashboardService dash, Queries q) {
        super(access, read);
        this.ledger = ledger; this.audit = audit; this.dash = dash; this.q = q;
    }

    @GetMapping("/painel")
    public String painel(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.READ, m, "painel");
        var k = dash.kpis(org);
        m.addAttribute("k", k);
        m.addAttribute("saldo", Brl.format(k.bankBalance()));
        m.addAttribute("entradas", Brl.format(k.inflow()));
        m.addAttribute("saidas", Brl.format(k.outflow()));
        m.addAttribute("taxa", Math.round(k.rate() * 1000) / 10.0);
        var months = dash.months(org, 6);
        m.addAttribute("meses", months);
        m.addAttribute("barras", months.isEmpty() ? null : Charts.bars(months.stream().map(DashboardService.MonthRow::label).toList(), months.stream().map(DashboardService.MonthRow::in).toList(), months.stream().map(DashboardService.MonthRow::out).toList()));
        var days = dash.balanceSeries(org, 30);
        m.addAttribute("dias", days);
        m.addAttribute("linha", days.isEmpty() ? null : Charts.line(days.stream().map(DashboardService.DayRow::label).toList(), days.stream().map(DashboardService.DayRow::balance).toList()));
        long semPar = k.divergences() == null ? 0 : k.divergences();
        long autoN = k.autoSuggestions() == null ? 0 : k.autoSuggestions(), ambN = k.ambiguous() == null ? 0 : k.ambiguous();
        long total = Math.max(1, k.bankTx());
        long[] counts = { k.matched(), autoN, ambN, semPar };
        String[] names = { "Conciliadas", "Sugestão sem ambiguidade", "Para revisão manual", "Sem par (divergência)" };
        String[] css = { "c-green", "c-blue", "c-amber", "c-red" };
        List<Object[]> estados = new java.util.ArrayList<>();
        double x = 0;
        for (int i = 0; i < 4; i++) { double w = 100.0 * counts[i] / total; estados.add(new Object[] { names[i], counts[i], css[i], Math.round(w * 10) / 10.0, Math.round(x * 10) / 10.0 }); x += w; }
        m.addAttribute("estados", estados);
        m.addAttribute("estadosOk", k.divergences() != null);
        var page = read.entries(org, 1, 6);
        m.addAttribute("recentes", page.rows().stream().map(LedgerController::row).toList());
        m.addAttribute("contas", read.balances(org).stream().filter(b -> "ASSET".equals(b.type())).limit(6).map(b -> new Object[] { b.code(), b.name(), Brl.format(b.balance()) }).toList());
        return "ledgerflow/painel";
    }

    static LocalDate date(String s) {
        try { return s == null || s.isBlank() ? null : LocalDate.parse(s.trim()); } catch (java.time.DateTimeException e) { return null; }
    }

    @GetMapping("/razao")
    public String razao(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(defaultValue = "1") int pagina,
                        @RequestParam(required = false) String busca, @RequestParam(required = false) String de, @RequestParam(required = false) String ate,
                        @RequestParam(required = false) Long conta, @RequestParam(required = false) String tipo, Model m) {
        ctx(u, org, Perm.READ, m, "razao");
        var page = q.entries(org, busca, date(de), date(ate), conta, tipo, pagina, 20);
        m.addAttribute("linhas", page.rows().stream().map(e -> new Object[] { e.id(), String.format("%02d/%02d/%d", e.postedOn().getDayOfMonth(), e.postedOn().getMonthValue(), e.postedOn().getYear()), e.description(), e.ref(), Brl.format(e.total()), e.reversal(), e.reversed() }).toList());
        m.addAttribute("pg", page.page()); m.addAttribute("pgs", page.pages()); m.addAttribute("total", page.total());
        m.addAttribute("paginas", Queries.pageWindow(page.page(), page.pages()));
        m.addAttribute("busca", busca); m.addAttribute("de", de); m.addAttribute("ate", ate); m.addAttribute("conta", conta); m.addAttribute("tipo", tipo);
        m.addAttribute("filtrado", (busca != null && !busca.isBlank()) || (de != null && !de.isBlank()) || (ate != null && !ate.isBlank()) || conta != null || (tipo != null && !tipo.isBlank()));
        m.addAttribute("contasOpc", q.accounts(org).stream().map(a -> new Object[] { a.id(), a.code() + " " + a.name() }).toList());
        return "ledgerflow/razao";
    }

    @GetMapping("/contas")
    public String contas(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.READ, m, "contas");
        m.addAttribute("contas", q.accounts(org).stream().map(a -> new Object[] { a.id(), a.code(), a.name(), tipo(a.type()), a.bank(), Brl.format(a.balance()), a.lines(), a.type() }).toList());
        m.addAttribute("tipos", Queries.TYPES.stream().sorted().map(t -> new Object[] { t, tipo(t) }).toList());
        return "ledgerflow/contas";
    }

    @PostMapping("/contas")
    public String criarConta(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam String codigo, @RequestParam String nome,
                             @RequestParam String tipo, @RequestParam(defaultValue = "false") boolean bancaria, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        String c = codigo.trim(), n = nome.trim();
        if (!c.matches("[0-9A-Za-z.\\-]{1,20}") || n.isEmpty() || n.length() > 120 || !Queries.TYPES.contains(tipo)) {
            ra.addFlashAttribute("erro", "Dados inválidos. O código aceita letras, números, ponto e hífen (até 20); o nome tem de 1 a 120 caracteres.");
            return "redirect:/app/" + org + "/contas";
        }
        try {
            long id = q.createAccount(org, c, n, tipo, bancaria && "ASSET".equals(tipo));
            audit.record(org, u.email(), "CRIAR_CONTA", "account", id, Map.of("codigo", c));
            ra.addFlashAttribute("ok", "Conta criada.");
        } catch (DuplicateKeyException e) {
            ra.addFlashAttribute("erro", "Já existe uma conta com o código " + c + " nesta organização.");
        }
        return "redirect:/app/" + org + "/contas";
    }

    @PostMapping("/contas/{id}")
    public String editarConta(@AuthenticationPrincipal AppUser u, @PathVariable long org, @PathVariable long id, @RequestParam String nome,
                              @RequestParam(defaultValue = "false") boolean bancaria, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        String n = nome.trim();
        if (n.isEmpty() || n.length() > 120) { ra.addFlashAttribute("erro", "O nome precisa ter de 1 a 120 caracteres."); return "redirect:/app/" + org + "/contas"; }
        if (q.updateAccount(org, id, n, bancaria)) { audit.record(org, u.email(), "EDITAR_CONTA", "account", id, Map.of()); ra.addFlashAttribute("ok", "Conta atualizada."); }
        else throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return "redirect:/app/" + org + "/contas";
    }

    @GetMapping("/lancamentos/novo")
    public String novo(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.WRITE, m, "razao");
        m.addAttribute("contas", read.balances(org).stream().map(b -> new Object[] { b.id(), b.code() + " " + b.name() }).toList());
        m.addAttribute("chave", java.util.UUID.randomUUID().toString());
        m.addAttribute("hoje", LocalDate.now().toString());
        return "ledgerflow/lancamento-form";
    }

    @PostMapping("/lancamentos")
    public String criar(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam String chave, @RequestParam String data,
                        @RequestParam String descricao, @RequestParam long debito, @RequestParam long credito, @RequestParam String valor, RedirectAttributes ra) {
        access.require(u, org, Perm.WRITE);
        try {
            if (debito == credito) throw new LedgerException(LedgerException.Kind.INVALID, "conta de debito e de credito devem ser diferentes");
            Money amt = StatementParser.parseMoney(valor);
            if (!amt.isPositive()) throw new LedgerException(LedgerException.Kind.INVALID, "valor deve ser positivo");
            String desc = descricao.trim();
            if (desc.isEmpty() || desc.length() > 255) throw new LedgerException(LedgerException.Kind.INVALID, "descricao de 1 a 255 caracteres");
            var posted = ledger.post(org, "web-" + chave, LocalDate.parse(data), desc, null, List.of(new Line(debito, Side.D, amt), new Line(credito, Side.C, amt)));
            if (!posted.replayed()) audit.record(org, u.email(), "LANCAR", "journal_entry", posted.entryId(), Map.of("valor", amt.toString()));
            ra.addFlashAttribute("ok", posted.replayed() ? "Lançamento já registrado (envio repetido ignorado)." : "Lançamento registrado.");
        } catch (LedgerException | IllegalArgumentException | java.time.DateTimeException e) {
            ra.addFlashAttribute("erro", "Não foi possível lançar: " + e.getMessage());
            return "redirect:/app/" + org + "/lancamentos/novo";
        }
        return "redirect:/app/" + org + "/razao";
    }

    @PostMapping("/lancamentos/{id}/estorno")
    public String estornar(@AuthenticationPrincipal AppUser u, @PathVariable long org, @PathVariable long id, @RequestParam String chave, RedirectAttributes ra) {
        access.require(u, org, Perm.WRITE);
        try {
            var posted = ledger.reverse(org, id, "web-est-" + chave, LocalDate.now(), "Estorno solicitado por " + u.email());
            if (!posted.replayed()) audit.record(org, u.email(), "ESTORNAR", "journal_entry", id, Map.of("estorno", String.valueOf(posted.entryId())));
            ra.addFlashAttribute("ok", "Estorno registrado.");
        } catch (LedgerException e) {
            ra.addFlashAttribute("erro", "Não foi possível estornar: " + e.getMessage());
        }
        return "redirect:/app/" + org + "/razao";
    }

    static String tipo(String t) {
        return switch (t) {
            case "ASSET" -> "Ativo";
            case "LIABILITY" -> "Passivo";
            case "EQUITY" -> "Patrimônio líquido";
            case "REVENUE" -> "Receita";
            case "EXPENSE" -> "Despesa";
            default -> t;
        };
    }

    static Object[] row(LedgerReadService.EntryRow e) {
        String d = String.format("%02d/%02d/%d", e.postedOn().getDayOfMonth(), e.postedOn().getMonthValue(), e.postedOn().getYear());
        return new Object[] { e.id(), d, e.description(), e.externalRef(), Brl.format(e.total()), e.reversal() };
    }
}
