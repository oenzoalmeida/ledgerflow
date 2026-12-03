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

    public ImportController(OrgAccess access, LedgerReadService read, ImportService imports, TransactionTemplate tx) {
        super(access, read);
        this.imports = imports; this.tx = tx;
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
            var out = imports.confirm(org, u.email(), p.fileName(), p.bytes(), tx);
            ra.addFlashAttribute("ok", out.accepted() + " transações importadas, " + out.duplicates() + " duplicadas ignoradas, " + out.rejected() + " linhas rejeitadas.");
        } catch (IllegalStateException | IllegalArgumentException e) {
            ra.addFlashAttribute("erro", "Importação não realizada: " + e.getMessage());
        }
        return "redirect:/app/" + org + "/importar";
    }
}
