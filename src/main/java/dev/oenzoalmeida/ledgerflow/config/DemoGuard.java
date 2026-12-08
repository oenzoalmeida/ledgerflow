package dev.oenzoalmeida.ledgerflow.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Demonstracao publica: as quatro contas e a senha sao publicas, entao qualquer visitante poderia trocar a senha,
 * desativar ou remover as outras contas. Estas escritas de identidade ficam bloqueadas (leitura continua liberada).
 * O pedido de link em /esqueci-senha continua liberado: so envia e-mail ao dono do endereco (enderecos @demo.test nunca recebem),
 * e a escrita da nova senha segue bloqueada aqui.
 * Os dados contabeis continuam editaveis e sao restaurados pelo DemoSeeder.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "ledgerflow.demo.public", havingValue = "true")
public class DemoGuard extends OncePerRequestFilter {
    private static final Pattern BLOCKED = Pattern.compile(
            "^/(conta/senha|conta/nome|conta/redefinir-link|redefinir-senha|convites(/.*)?|plataforma(/.*)?|app/[^/]+/equipe(/.*)?|app/[^/]+/configuracoes/organizacao)/?$");

    private static String path(HttpServletRequest req) {
        String u = req.getRequestURI();
        String ctx = req.getContextPath();
        if (ctx != null && !ctx.isEmpty() && u.startsWith(ctx)) u = u.substring(ctx.length());
        int semi = u.indexOf(';');
        return semi >= 0 ? u.substring(0, semi) : u;
    }

    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String m = req.getMethod();
        boolean write = !("GET".equals(m) || "HEAD".equals(m) || "OPTIONS".equals(m));
        if (write && BLOCKED.matcher(path(req)).matches()) {
            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.setContentType("text/plain;charset=UTF-8");
            res.getWriter().write("Esta ação está desativada na demonstração pública (senhas, equipe e plataforma são somente leitura).");
            return;
        }
        chain.doFilter(req, res);
    }
}
