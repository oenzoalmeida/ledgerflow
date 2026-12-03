package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.auth.*;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerException;
import dev.oenzoalmeida.ledgerflow.reconciliation.Reconciler;
import dev.oenzoalmeida.ledgerflow.reconciliation.ReconciliationService;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/app/{org}")
public class ReconciliationController extends OrgController {
    private final ReconciliationService rec;
    public ReconciliationController(OrgAccess access, LedgerReadService read, ReconciliationService rec) { super(access, read); this.rec = rec; }

    private static Object[] item(Reconciler.Item i) {
        return new Object[] { i.id(), String.format("%02d/%02d/%d", i.date().getDayOfMonth(), i.date().getMonthValue(), i.date().getYear()), i.description(), i.ref(), Brl.format(i.amount()) };
    }
    private static List<Object[]> sugg(List<ReconciliationService.Suggestion> l) {
        return l.stream().map(s -> new Object[] { item(s.bank()), item(s.entry()), Math.round(s.score() * 100) + "%" }).toList();
    }

    @GetMapping("/extrato")
    public String extrato(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(defaultValue = "1") int pagina, Model m) {
        ctx(u, org, Perm.READ, m, "extrato");
        var pg = read.bankTransactions(org, pagina, 20);
        m.addAttribute("linhas", pg.rows().stream().map(b -> new Object[] { b.id(), String.format("%02d/%02d/%d", b.bookedOn().getDayOfMonth(), b.bookedOn().getMonthValue(), b.bookedOn().getYear()), b.description(), b.ref(), Brl.format(b.amount()), b.matched() }).toList());
        m.addAttribute("pg", pg.page()); m.addAttribute("pgs", pg.pages()); m.addAttribute("total", pg.total());
        return "ledgerflow/extrato";
    }

    @GetMapping("/conciliacao")
    public String conciliacao(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.READ, m, "conciliacao");
        var ov = rec.overview(org);
        m.addAttribute("auto", sugg(ov.auto()));
        m.addAttribute("ambiguas", sugg(ov.ambiguous()));
        m.addAttribute("conciliadas", rec.matchedCount(org));
        return "ledgerflow/conciliacao";
    }

    @PostMapping("/conciliacao/confirmar")
    public String confirmar(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam long banco, @RequestParam long lancamento, RedirectAttributes ra) {
        access.require(u, org, Perm.WRITE);
        try {
            ra.addFlashAttribute("ok", rec.confirmManual(org, u.email(), banco, lancamento) ? "Par conciliado." : "Esse par já havia sido conciliado por outra pessoa.");
        } catch (LedgerException e) { ra.addFlashAttribute("erro", "Não conciliado: " + e.getMessage()); }
        return "redirect:/app/" + org + "/conciliacao";
    }

    @PostMapping("/conciliacao/automatica")
    public String automatica(@AuthenticationPrincipal AppUser u, @PathVariable long org, RedirectAttributes ra) {
        access.require(u, org, Perm.WRITE);
        ra.addFlashAttribute("ok", rec.confirmAuto(org, u.email()) + " pares sem ambiguidade confirmados.");
        return "redirect:/app/" + org + "/conciliacao";
    }

    @GetMapping("/divergencias")
    public String divergencias(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.READ, m, "divergencias");
        var ov = rec.overview(org);
        var sugeridos = new java.util.HashSet<Long>();
        ov.ambiguous().forEach(s -> { sugeridos.add(s.bank().id()); });
        ov.auto().forEach(s -> sugeridos.add(s.bank().id()));
        m.addAttribute("banco", ov.bankUnmatched().stream().filter(b -> !sugeridos.contains(b.id())).map(ReconciliationController::item).toList());
        var sugE = new java.util.HashSet<Long>();
        ov.ambiguous().forEach(s -> sugE.add(s.entry().id())); ov.auto().forEach(s -> sugE.add(s.entry().id()));
        m.addAttribute("razao", ov.entriesUnmatched().stream().filter(e -> !sugE.contains(e.id())).map(ReconciliationController::item).toList());
        m.addAttribute("totalBanco", Brl.format(ov.bankTotal()));
        m.addAttribute("totalRazao", Brl.format(ov.entryTotal()));
        m.addAttribute("diferenca", Brl.format(ov.bankTotal().minus(ov.entryTotal())));
        return "ledgerflow/divergencias";
    }
}
