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
        var c = k.counts();
        long total = Math.max(1, k.bankTx());
        List<Object[]> estados = new java.util.ArrayList<>();
        if (c.available()) {
            long[] counts = { c.matched(), c.autoReady(), c.manualReview(), c.divergent() };
            String[] names = { "Conciliadas", "Prontas para confirmar", "Em revisão manual", "Divergentes (sem par)" };
            String[] css = { "c-green", "c-blue", "c-amber", "c-red" };
            double x = 0;
            for (int i = 0; i < 4; i++) { double w = 100.0 * counts[i] / total; estados.add(new Object[] { names[i], counts[i], css[i], Math.round(w * 10) / 10.0, Math.round(x * 10) / 10.0 }); x += w; }
        } else {
            double w = 100.0 * c.matched() / total;
            estados.add(new Object[] { "Conciliadas", c.matched(), "c-green", Math.round(w * 10) / 10.0, 0.0 });
            estados.add(new Object[] { "Pendentes (detalhe indisponível)", c.bankPending(), "c-amber", Math.round((100 - w) * 10) / 10.0, Math.round(w * 10) / 10.0 });
        }
        m.addAttribute("c", c);
        m.addAttribute("estados", estados);
        m.addAttribute("estadosOk", c.available());
        m.addAttribute("limiteCalculo", dev.oenzoalmeida.ledgerflow.reconciliation.ReconciliationService.OVERVIEW_CAP);
        var page = read.entries(org, 1, 6);
        m.addAttribute("recentes", page.rows().stream().map(LedgerController::row).toList());
        m.addAttribute("contas", read.balances(org).stream().filter(b -> "ASSET".equals(b.type())).limit(6).map(b -> new Object[] { b.code(), b.name(), Brl.format(b.balance()) }).toList());
        return "ledgerflow/painel";
    }

    static LocalDate date(String s) {
        try { return s == null || s.isBlank() ? null : Fmt.parse(s); } catch (java.time.DateTimeException e) { return null; }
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
        m.addAttribute("contas", q.accounts(org).stream().map(a -> new Object[] { a.id(), a.code(), a.name(), tipo(a.type()), a.bank(), Brl.format(a.balance()), a.lines(), a.type(), a.active(), a.balance().value().signum() == 0 }).toList());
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

    static final int FORM_ROWS = 10;

    private void formModel(long org, Model m, String chave, String data, String descricao, List<String[]> rows) {
        m.addAttribute("contas", q.accounts(org).stream().filter(Queries.AccountRow::active).map(b -> new Object[] { b.id(), b.code() + " " + b.name() }).toList());
        m.addAttribute("chave", chave);
        m.addAttribute("hoje", data);
        m.addAttribute("descricao", descricao);
        m.addAttribute("linhasForm", rows);
        m.addAttribute("maxLinhas", LedgerService.MAX_LINES);
    }

    @PostMapping("/contas/{id}/situacao")
    public String situacaoConta(@AuthenticationPrincipal AppUser u, @PathVariable long org, @PathVariable long id, @RequestParam boolean ativa, RedirectAttributes ra) {
        access.require(u, org, Perm.ADMIN);
        String r = q.setAccountActive(org, id, ativa);
        if ("NOT_FOUND".equals(r)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (r != null) ra.addFlashAttribute("erro", r);
        else { audit.record(org, u.email(), ativa ? "REATIVAR_CONTA" : "INATIVAR_CONTA", "account", id, Map.of()); ra.addFlashAttribute("ok", ativa ? "Conta reativada." : "Conta inativada. O histórico foi preservado e ela não aceita novos lançamentos."); }
        return "redirect:/app/" + org + "/contas";
    }

    @GetMapping("/lancamentos/novo")
    public String novo(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.WRITE, m, "razao");
        List<String[]> rows = new java.util.ArrayList<>();
        for (int i = 0; i < FORM_ROWS; i++) rows.add(new String[] { "", i == 0 ? "D" : i == 1 ? "C" : "D", "" });
        formModel(org, m, java.util.UUID.randomUUID().toString(), Fmt.date(LocalDate.now(Fmt.ZONE)), "", rows);
        return "ledgerflow/lancamento-form";
    }

    /**
     * Lancamento com duas ou mais partidas. Cada linha tem conta, lado (debito/credito) e valor. Linhas totalmente em branco
     * sao ignoradas; linha pela metade e erro. Soma de debitos precisa ser igual a de creditos (validada aqui e no banco).
     */
    @PostMapping("/lancamentos")
    public String criar(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam String chave, @RequestParam String data,
                        @RequestParam String descricao, @RequestParam(required = false) List<String> conta, @RequestParam(required = false) List<String> lado,
                        @RequestParam(required = false) List<String> valor, @RequestParam(required = false) Long debito, @RequestParam(required = false) Long credito,
                        @RequestParam(name = "valor1", required = false) String valorSimples, RedirectAttributes ra, Model m) {
        Role papel = access.require(u, org, Perm.WRITE);
        List<String[]> echo = new java.util.ArrayList<>();
        try {
            // compatibilidade com o formulario simples (um debito, um credito, um valor)
            if (conta == null && debito != null && credito != null) {
                conta = List.of(String.valueOf(debito), String.valueOf(credito)); lado = List.of("D", "C");
                String v = valorSimples != null ? valorSimples : (valor != null && !valor.isEmpty() ? valor.get(0) : "");
                valor = List.of(v, v);
            }
            if (conta == null || lado == null || valor == null || conta.size() != lado.size() || conta.size() != valor.size()) throw new LedgerException(LedgerException.Kind.INVALID, "formulario incompleto");
            List<Line> lines = new java.util.ArrayList<>();
            for (int i = 0; i < conta.size(); i++) {
                echo.add(new String[] { conta.get(i), lado.get(i), valor.get(i) });
                boolean emptyRow = (conta.get(i) == null || conta.get(i).isBlank()) && (valor.get(i) == null || valor.get(i).isBlank());
                if (emptyRow) continue;
                if (conta.get(i) == null || conta.get(i).isBlank() || valor.get(i) == null || valor.get(i).isBlank()) throw new LedgerException(LedgerException.Kind.INVALID, "a linha " + (i + 1) + " está incompleta: informe conta e valor");
                Side sd = "C".equals(lado.get(i)) ? Side.C : "D".equals(lado.get(i)) ? Side.D : null;
                if (sd == null) throw new LedgerException(LedgerException.Kind.INVALID, "a linha " + (i + 1) + " precisa ser débito ou crédito");
                Money amt = StatementParser.parseMoney(valor.get(i));
                if (!amt.isPositive()) throw new LedgerException(LedgerException.Kind.INVALID, "o valor da linha " + (i + 1) + " deve ser positivo");
                lines.add(new Line(Long.parseLong(conta.get(i).trim()), sd, amt));
            }
            String desc = descricao.trim();
            if (desc.isEmpty() || desc.length() > 255) throw new LedgerException(LedgerException.Kind.INVALID, "a descrição precisa ter de 1 a 255 caracteres");
            Money deb = lines.stream().filter(l -> l.side() == Side.D).map(Line::amount).reduce(Money.ZERO, Money::plus);
            Money cre = lines.stream().filter(l -> l.side() == Side.C).map(Line::amount).reduce(Money.ZERO, Money::plus);
            if (deb.compareTo(cre) != 0) throw new LedgerException(LedgerException.Kind.UNBALANCED, "débitos (" + Brl.format(deb) + ") e créditos (" + Brl.format(cre) + ") precisam ser iguais");
            var posted = ledger.post(org, "web-" + chave, Fmt.parse(data), desc, null, lines);
            if (!posted.replayed()) audit.record(org, u.email(), "LANCAR", "journal_entry", posted.entryId(), Map.of("valor", deb.toString(), "linhas", String.valueOf(lines.size())));
            ra.addFlashAttribute("ok", posted.replayed() ? "Lançamento já registrado (envio repetido ignorado)." : "Lançamento registrado com " + lines.size() + " linhas.");
        } catch (LedgerException | IllegalArgumentException | java.time.DateTimeException e) {
            ctx(u, org, Perm.WRITE, m, "razao");
            while (echo.size() < FORM_ROWS) echo.add(new String[] { "", "D", "" });
            m.addAttribute("erro", "Não foi possível lançar: " + (e instanceof NumberFormatException ? "conta inválida" : e instanceof java.time.DateTimeException ? "data inválida, use dd/mm/aaaa" : e.getMessage()));
            formModel(org, m, chave, data, descricao, echo);
            return "ledgerflow/lancamento-form";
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
