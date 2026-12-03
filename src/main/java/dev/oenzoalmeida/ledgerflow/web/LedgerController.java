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

    public LedgerController(OrgAccess access, LedgerReadService read, LedgerService ledger, AuditService audit) {
        super(access, read);
        this.ledger = ledger; this.audit = audit;
    }

    @GetMapping("/painel")
    public String painel(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.READ, m, "painel");
        m.addAttribute("contas", read.balances(org).stream().map(b -> new Object[] { b.code(), b.name(), tipo(b.type()), Brl.format(b.balance()), b.balance().isPositive() ? "devedor" : (b.balance().isZero() ? "zerado" : "credor") }).toList());
        var page = read.entries(org, 1, 5);
        m.addAttribute("recentes", page.rows().stream().map(LedgerController::row).toList());
        m.addAttribute("totalLancamentos", page.total());
        return "ledgerflow/painel";
    }

    @GetMapping("/razao")
    public String razao(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(defaultValue = "1") int pagina, Model m) {
        ctx(u, org, Perm.READ, m, "razao");
        var page = read.entries(org, pagina, 20);
        m.addAttribute("linhas", page.rows().stream().map(LedgerController::row).toList());
        m.addAttribute("pg", page.page());
        m.addAttribute("pgs", page.pages());
        m.addAttribute("total", page.total());
        return "ledgerflow/razao";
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
