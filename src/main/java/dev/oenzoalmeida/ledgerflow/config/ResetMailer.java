package dev.oenzoalmeida.ledgerflow.config;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Envio do link de redefinicao de senha pela API transacional da Brevo (plano gratuito, sem dependencia nova).
 * A chave vem so de variavel de ambiente (BREVO_API_KEY); nunca vai ao repositorio, a log ou a resposta.
 * O envio e assincrono para que o tempo de resposta de /esqueci-senha nao revele se a conta existe.
 * Nenhum log contem o link, o token ou a chave: so o resultado (HTTP) e o motivo generico de falha.
 */
@Component
public class ResetMailer {
    private static final Logger log = LoggerFactory.getLogger(ResetMailer.class);
    private final String apiKey, fromEmail, fromName, apiUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r, "ledgerflow-mail"); t.setDaemon(true); return t; });

    public ResetMailer(@Value("${ledgerflow.mail.api-key:}") String apiKey,
                       @Value("${ledgerflow.mail.from:}") String fromEmail,
                       @Value("${ledgerflow.mail.from-name:LedgerFlow}") String fromName,
                       @Value("${ledgerflow.mail.api-url:https://api.brevo.com/v3/smtp/email}") String apiUrl) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.fromEmail = fromEmail == null ? "" : fromEmail.trim();
        this.fromName = fromName == null || fromName.isBlank() ? "LedgerFlow" : fromName.trim();
        this.apiUrl = apiUrl;
    }

    public boolean enabled() { return !apiKey.isEmpty() && !fromEmail.isEmpty(); }

    /** Enderecos do conjunto de exemplo (dominio reservado) nunca recebem e-mail. */
    public static boolean deliverable(String email) {
        if (email == null) return false;
        String e = email.trim().toLowerCase(java.util.Locale.ROOT);
        return e.matches("[^\\s@<>\",;]+@[^\\s@<>\",;]+\\.[^\\s@<>\",;]+") && !e.endsWith("@demo.test");
    }

    public void sendResetAsync(String to, String link) {
        pool.execute(() -> {
            try {
                var req = HttpRequest.newBuilder(URI.create(apiUrl)).timeout(Duration.ofSeconds(10))
                        .header("api-key", apiKey).header("accept", "application/json").header("content-type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body(to, link))).build();
                int code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
                if (code / 100 != 2) log.warn("envio do e-mail de redefinicao recusado pelo provedor (HTTP {})", code);
            } catch (Exception e) {
                log.warn("envio do e-mail de redefinicao falhou ({})", e.getClass().getSimpleName());
            }
        });
    }

    public String body(String to, String link) {
        String text = "Você pediu para redefinir a senha da sua conta no LedgerFlow.\n\nAbra o link abaixo para escolher uma nova senha. Ele vale por 30 minutos e funciona uma única vez:\n\n"
                + link + "\n\nSe não foi você, ignore esta mensagem: nada muda na sua conta.";
        return "{\"sender\":{\"name\":" + q(fromName) + ",\"email\":" + q(fromEmail) + "},"
                + "\"to\":[{\"email\":" + q(to) + "}],"
                + "\"subject\":" + q("Redefinição de senha do LedgerFlow") + ","
                + "\"textContent\":" + q(text) + "}";
    }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\"); case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.append('"').toString();
    }
}
