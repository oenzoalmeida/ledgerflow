package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.auth.*;
import dev.oenzoalmeida.ledgerflow.imports.ImportService;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Importacao de extrato CSV/OFX em duas etapas: previa (nada e gravado) e confirmacao. */
@Controller
@RequestMapping("/app/{org}")
public class ImportController extends OrgController {
    record Pending(long org, String token, String fileName, byte[] bytes) {}
    private final ImportService imports;
    private final TransactionTemplate tx;
    private final dev.oenzoalmeida.ledgerflow.jobs.JobService jobs;
    private final dev.oenzoalmeida.ledgerflow.jobs.JobWorker worker;

    public ImportController(OrgAccess access, LedgerReadService read, ImportService imports, TransactionTemplate tx, dev.oenzoalmeida.ledgerflow.jobs.JobService jobs, dev.oenzoalmeida.ledgerflow.jobs.JobWorker worker) {
        super(access, read);
        this.imports = imports; this.tx = tx; this.jobs = jobs; this.worker = worker;
    }

    @GetMapping("/importar")
    public String form(@AuthenticationPrincipal AppUser u, @PathVariable long org, Model m) {
        ctx(u, org, Perm.WRITE, m, "importar");
        m.addAttribute("historico", imports.history(org));
        return "ledgerflow/importar";
    }

    @PostMapping("/importar/previa")
    public String previa(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam("arquivo") MultipartFile file, HttpSession session, Model m) throws IOException {
        ctx(u, org, Perm.WRITE, m, "importar");
        m.addAttribute("historico", imports.history(org));
        try {
            byte[] bytes = file.getBytes();
            String name = file.getOriginalFilename() == null ? "extrato" : file.getOriginalFilename().replaceAll("[\\r\\n]", " ");
            var pv = imports.preview(org, name, bytes);
            String token = UUID.randomUUID().toString();
            session.setAttribute("pendingImport", new Pending(org, token, name, bytes));
            m.addAttribute("pv", pv);
            m.addAttribute("token", token);
            m.addAttribute("arquivo", name);
        } catch (IllegalArgumentException e) {
            m.addAttribute("erro", "Arquivo recusado: " + e.getMessage());
        }
        return "ledgerflow/importar";
    }

    @PostMapping("/importar/confirmar")
    public String confirmar(@AuthenticationPrincipal AppUser u, @PathVariable long org, @RequestParam String token, HttpSession session, RedirectAttributes ra) {
        access.require(u, org, Perm.WRITE);
        Object o = session.getAttribute("pendingImport");
        if (!(o instanceof Pending p) || p.org() != org || !p.token().equals(token)) {
            ra.addFlashAttribute("erro", "Prévia expirada ou inválida. Envie o arquivo de novo.");
            return "redirect:/app/" + org + "/importar";
        }
        session.removeAttribute("pendingImport");
        try {
            // A importacao grava milhares de linhas: vai para a fila persistente. A chave por conteudo impede processar o mesmo arquivo duas vezes.
            String key = "import-" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(p.bytes()));
            String params = dev.oenzoalmeida.ledgerflow.audit.AuditService.json(java.util.Map.of("arquivo", p.fileName().length() > 80 ? p.fileName().substring(0, 80) : p.fileName()));
            var q = jobs.enqueue(org, dev.oenzoalmeida.ledgerflow.jobs.JobService.Kind.IMPORT_STATEMENT, key, u.email(), params, p.bytes(), 3, dev.oenzoalmeida.ledgerflow.jobs.JobService.fingerprint(dev.oenzoalmeida.ledgerflow.jobs.JobService.Kind.IMPORT_STATEMENT, "", p.bytes()));
            worker.kick();
            ra.addFlashAttribute("ok", q.created() ? "Importação enfileirada. Acompanhe o andamento em Processamentos." : "Este arquivo já foi enviado para processamento. Veja o resultado em Processamentos.");
            return "redirect:/app/" + org + "/processamentos";
        } catch (dev.oenzoalmeida.ledgerflow.jobs.JobService.IdempotencyConflictException e) {
            ra.addFlashAttribute("erro", "Esta chave de envio já foi usada com outro conteúdo. Envie o arquivo de novo.");
            return "redirect:/app/" + org + "/importar";
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
