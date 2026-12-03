package dev.oenzoalmeida.ledgerflow.web;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Telas do LedgerFlow (pt-BR). Toda rota leva a organizacao e todas as consultas filtram por ela.
 * A autenticacao e a autorizacao por papel ainda NAO estao ligadas a estas rotas: o controller
 * nao esta no escaneamento da aplicacao PratoJa e so e exercitado nos testes.
 */
@Controller
@RequestMapping("/app/{org}")
public class LedgerController {
    private final LedgerReadService read;
    public LedgerController(LedgerReadService read) { this.read = read; }

    private String orgName(long org) {
        String name = read.organizationName(org);
        if (name == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return name;
    }

    @GetMapping("/painel")
    public String painel(@PathVariable long org, Model m) {
        m.addAttribute("org", org);
        m.addAttribute("orgName", orgName(org));
        m.addAttribute("pagina", "painel");
        var balances = read.balances(org).stream().map(b -> new Object[] { b.code(), b.name(), tipo(b.type()), Brl.format(b.balance()), b.balance().isPositive() ? "devedor" : (b.balance().isZero() ? "zerado" : "credor") }).toList();
        m.addAttribute("contas", balances);
        var page = read.entries(org, 1, 5);
        m.addAttribute("recentes", page.rows().stream().map(LedgerController::row).toList());
        m.addAttribute("totalLancamentos", page.total());
        return "ledgerflow/painel";
    }

    @GetMapping("/razao")
    public String razao(@PathVariable long org, @RequestParam(defaultValue = "1") int pagina, Model m) {
        m.addAttribute("org", org);
        m.addAttribute("orgName", orgName(org));
        m.addAttribute("pagina", "razao");
        var page = read.entries(org, pagina, 20);
        m.addAttribute("linhas", page.rows().stream().map(LedgerController::row).toList());
        m.addAttribute("pg", page.page());
        m.addAttribute("pgs", page.pages());
        m.addAttribute("total", page.total());
        return "ledgerflow/razao";
    }

    private static String tipo(String t) {
        return switch (t) {
            case "ASSET" -> "Ativo";
            case "LIABILITY" -> "Passivo";
            case "EQUITY" -> "Patrimônio líquido";
            case "REVENUE" -> "Receita";
            case "EXPENSE" -> "Despesa";
            default -> t;
        };
    }

    private static Object[] row(LedgerReadService.EntryRow e) {
        String d = e.postedOn().getDayOfMonth() / 10 + "" + e.postedOn().getDayOfMonth() % 10 + "/" + (e.postedOn().getMonthValue() / 10) + (e.postedOn().getMonthValue() % 10) + "/" + e.postedOn().getYear();
        return new Object[] { e.id(), d, e.description(), e.externalRef(), Brl.format(e.total()), e.reversal() };
    }
}
