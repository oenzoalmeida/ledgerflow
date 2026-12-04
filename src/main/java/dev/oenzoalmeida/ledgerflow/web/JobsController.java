package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.auth.AppUser;
import dev.oenzoalmeida.ledgerflow.auth.OrgAccess;
import dev.oenzoalmeida.ledgerflow.auth.Perm;
import dev.oenzoalmeida.ledgerflow.jobs.JobService;
import dev.oenzoalmeida.ledgerflow.jobs.JobWorker;
import java.util.Set;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Fila de processamentos da organizacao: importacoes e conciliacoes em lote. */
@Controller
@RequestMapping("/app/{org}")
public class JobsController extends OrgController {
    private static final Set<String> STATUS = Set.of("QUEUED", "RUNNING", "SUCCEEDED", "FAILED");
    private final JobService jobs;
    private final JobWorker worker;
    private final dev.oenzoalmeida.ledgerflow.audit.AuditService audit;
    public JobsController(OrgAccess access, LedgerReadService read, JobService jobs, JobWorker worker, dev.oenzoalmeida.ledgerflow.audit.AuditService audit) {
        super(access, read); this.jobs = jobs; this.worker = worker; this.audit = audit;
    }

    static String rotulo(String s) {
        return switch (s) { case "QUEUED" -> "Na fila"; case "RUNNING" -> "Em andamento"; case "SUCCEEDED" -> "Concluído"; case "FAILED" -> "Falhou"; default -> s; };
    }
    static String css(String s) {
        return switch (s) { case "SUCCEEDED" -> "ok"; case "FAILED" -> "bad"; case "RUNNING" -> "info"; default -> "warn"; };
    }

    @GetMapping("/processamentos")
    public String lista(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam(defaultValue = "1") int pagina, @RequestParam(required = false) String situacao, Model m) {
        ctx(u, org, Perm.READ, m, "processamentos");
        String st = situacao != null && STATUS.contains(situacao) ? situacao : null;
        int p = Math.max(1, pagina);
        long total = jobs.count(org, st);
        int pgs = (int) Math.max(1, (total + 19) / 20);
        m.addAttribute("itens", jobs.list(org, st, p, 20).stream().map(j -> new Object[] { j.id(), "IMPORT_STATEMENT".equals(j.kind()) ? "Importação de extrato" : "Conciliação em lote",
                rotulo(j.status()), css(j.status()), j.attempts() + "/" + j.maxAttempts(), j.result(), j.error(), j.createdAt().toLocalDateTime().toString().replace('T', ' ').substring(0, 16),
                "FAILED".equals(j.status()), j.actor() }).toList());
        m.addAttribute("pg", p); m.addAttribute("pgs", pgs); m.addAttribute("total", total); m.addAttribute("paginas", Queries.pageWindow(p, pgs));
        m.addAttribute("situacao", st);
        m.addAttribute("filtrado", st != null);
        return "ledgerflow/processamentos";
    }

    @PostMapping("/processamentos/{id}/repetir")
    public String repetir(@AuthenticationPrincipal AppUser u, @PathVariable long org, @PathVariable long id, RedirectAttributes ra) {
        access.require(u, org, Perm.WRITE);
        if (jobs.retry(org, id)) {
            audit.record(org, u.email(), "REPETIR_PROCESSAMENTO", "job", id, java.util.Map.of());
            worker.kick();
            ra.addFlashAttribute("ok", "Processamento recolocado na fila.");
        } else ra.addFlashAttribute("erro", "Só é possível repetir processamentos que falharam.");
        return "redirect:/app/" + org + "/processamentos";
    }
}
