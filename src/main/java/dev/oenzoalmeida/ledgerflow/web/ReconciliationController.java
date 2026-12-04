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
    private final Queries q;
    private final dev.oenzoalmeida.ledgerflow.jobs.JobService jobs;
    private final dev.oenzoalmeida.ledgerflow.jobs.JobWorker worker;
    public ReconciliationController(OrgAccess access, LedgerReadService read, ReconciliationService rec, Queries q, dev.oenzoalmeida.ledgerflow.jobs.JobService jobs, dev.oenzoalmeida.ledgerflow.jobs.JobWorker worker) {
        super(access, read); this.rec = rec; this.q = q; this.jobs = jobs; this.worker = worker;
    }

    private static Object[] item(Reconciler.Item i) {
        return new Object[] { i.id(), String.format("%02d/%02d/%d", i.date().getDayOfMonth(), i.date().getMonthValue(), i.date().getYear()), i.description(), i.ref(), Brl.format(i.amount()) };
    }
    private static List<Object[]> sugg(List<ReconciliationService.Suggestion> l) {
        return l.stream().map(s -> new Object[] { item(s.bank()), item(s.entry()), Math.round(s.score() * 100) + "%" }).toList();
    }

    @GetMapping("/extrato")
    public String extrato(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(defaultValue = "1") int pagina,
                          @RequestParam(required = false) String busca, @RequestParam(required = false) String de, @RequestParam(required = false) String ate,
                          @RequestParam(required = false) String situacao, @RequestParam(required = false) String sentido, Model m) {
        ctx(u, org, Perm.READ, m, "extrato");
        var pg = q.bank(org, busca, LedgerController.date(de), LedgerController.date(ate), situacao, sentido, pagina, 20);
        m.addAttribute("linhas", pg.rows().stream().map(b -> new Object[] { b.id(), String.format("%02d/%02d/%d", b.bookedOn().getDayOfMonth(), b.bookedOn().getMonthValue(), b.bookedOn().getYear()), b.description(), b.ref(), Brl.format(b.amount()), b.matched(), b.amount().isPositive() }).toList());
        m.addAttribute("pg", pg.page()); m.addAttribute("pgs", pg.pages()); m.addAttribute("total", pg.total());
        m.addAttribute("paginas", Queries.pageWindow(pg.page(), pg.pages()));
        m.addAttribute("busca", busca); m.addAttribute("de", de); m.addAttribute("ate", ate); m.addAttribute("situacao", situacao); m.addAttribute("sentido", sentido);
        m.addAttribute("filtrado", (busca != null && !busca.isBlank()) || (de != null && !de.isBlank()) || (ate != null && !ate.isBlank()) || (situacao != null && !situacao.isBlank()) || (sentido != null && !sentido.isBlank()));
        return "ledgerflow/extrato";
    }

    @GetMapping("/conciliacao")
    public String conciliacao(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.READ, m, "conciliacao");
        var ov = rec.overview(org);
        m.addAttribute("auto", sugg(ov.auto()));
        m.addAttribute("ambiguas", sugg(ov.ambiguous()));
        m.addAttribute("conciliadas", rec.matchedCount(org));
        var c = rec.config(org);
        m.addAttribute("janela", c.windowDays()); m.addAttribute("limiar", String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.2f", c.autoThreshold()));
        m.addAttribute("minimo", String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.2f", c.minScore())); m.addAttribute("margem", String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.2f", c.margin()));
        m.addAttribute("chave", java.util.UUID.randomUUID().toString());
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

    /** Confirmacao em lote: vai para a fila persistente (pode envolver milhares de pares). */
    @PostMapping("/conciliacao/automatica")
    public String automatica(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam String chave, RedirectAttributes ra) {
        access.require(u, org, Perm.WRITE);
        if (chave.length() > 60) chave = chave.substring(0, 60);
        dev.oenzoalmeida.ledgerflow.jobs.JobService.Enqueued r;
        try { r = jobs.enqueue(org, dev.oenzoalmeida.ledgerflow.jobs.JobService.Kind.RECONCILE_AUTO, "auto-" + chave, u.email(), "{}", null, 3); }
        catch (dev.oenzoalmeida.ledgerflow.jobs.JobService.IdempotencyConflictException e) { ra.addFlashAttribute("erro", "Pedido duplicado com conteúdo diferente."); return "redirect:/app/" + org + "/conciliacao"; }
        worker.kick();
        ra.addFlashAttribute("ok", r.created() ? "Conciliação em lote enfileirada. Acompanhe em Processamentos." : "Este pedido já foi enviado. Veja o resultado em Processamentos.");
        return "redirect:/app/" + org + "/processamentos";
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
