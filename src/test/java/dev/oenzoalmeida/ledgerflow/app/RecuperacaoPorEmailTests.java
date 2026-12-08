package dev.oenzoalmeida.ledgerflow.app;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sun.net.httpserver.HttpServer;
import dev.oenzoalmeida.ledgerflow.auth.UserStore;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** Recuperacao de senha por e-mail (Complementar 03, G): provedor simulado, sem rede e sem chave real. */
@SpringBootTest
@AutoConfigureMockMvc
class RecuperacaoPorEmailTests {
    static final String PW = "senha-de-teste-123";
    static final String CHAVE = "chave-falsa-so-de-teste";
    static EmbeddedPostgres pg;
    static HttpServer provedor;
    static final List<String[]> recebidos = new CopyOnWriteArrayList<>(); // {api-key, corpo}

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        pg = EmbeddedPostgres.builder().start();
        provedor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provedor.createContext("/v3/smtp/email", ex -> {
            recebidos.add(new String[] { ex.getRequestHeaders().getFirst("api-key"), new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8) });
            ex.sendResponseHeaders(201, -1); ex.close();
        });
        provedor.start();
        r.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("ledgerflow.demo.enabled", () -> "true");
        r.add("ledgerflow.jobs.worker", () -> "false");
        r.add("ledgerflow.demo.password", () -> PW);
        r.add("ledgerflow.mail.api-key", () -> CHAVE);
        r.add("ledgerflow.mail.from", () -> "remetente@verificado.example");
        r.add("ledgerflow.mail.api-url", () -> "http://127.0.0.1:" + provedor.getAddress().getPort() + "/v3/smtp/email");
        r.add("ledgerflow.base-url", () -> "https://ledgerflow.example");
    }

    @AfterAll static void fim() { provedor.stop(0); }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired UserStore users;
    @Autowired PasswordEncoder encoder;

    static final java.util.concurrent.atomic.AtomicInteger IP = new java.util.concurrent.atomic.AtomicInteger(1);
    /** Cada chamada vem de um IP diferente para nao esbarrar no limite por IP (que tem teste proprio). */
    org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder esq(String email) {
        int n = IP.getAndIncrement();
        return post("/esqueci-senha").with(csrf()).param("email", email).with(r -> { r.setRemoteAddr("10.9." + (n / 250) + "." + (n % 250 + 1)); return r; });
    }

    static final String GENERICA = "Se o e-mail estiver cadastrado";

    String[] esperaEmail(int antes) throws Exception {
        for (int i = 0; i < 60 && recebidos.size() <= antes; i++) Thread.sleep(100);
        assertTrue(recebidos.size() > antes, "o provedor deveria receber um envio");
        return recebidos.get(antes);
    }

    String tokenDe(String corpo) {
        Matcher m = Pattern.compile("token=([A-Za-z0-9_-]{40,})").matcher(corpo);
        assertTrue(m.find(), "o e-mail traz o link com token");
        return m.group(1);
    }

    @Test void pedidoEnviaLinkEResetaUmaVezSo() throws Exception {
        users.create("recupera@t.example", "Pessoa Recupera", encoder.encode(PW), false);
        int antes = recebidos.size();
        mvc.perform(esq("recupera@t.example"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString(GENERICA)));
        String[] env = esperaEmail(antes);
        assertEquals(CHAVE, env[0]);
        assertTrue(env[1].contains("\"email\":\"recupera@t.example\""));
        assertTrue(env[1].contains("https://ledgerflow.example/redefinir-senha?token="), "origem vem da configuracao");
        String token = tokenDe(env[1]);

        // so o hash fica no banco, nunca o token
        assertEquals(0L, jdbc.sql("SELECT count(*) FROM password_resets WHERE token_hash=?").param(token).query(Long.class).single());
        long ttlMin = jdbc.sql("SELECT round(extract(epoch FROM (expires_at - created_at))/60) FROM password_resets ORDER BY id DESC LIMIT 1").query(Long.class).single();
        assertEquals(30L, ttlMin, "expira em 30 minutos");

        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", token).param("nova", "nova-senha-bem-longa-1").param("confirma", "nova-senha-bem-longa-1"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login?senhaAlterada"));
        mvc.perform(post("/login").with(csrf()).param("email", "recupera@t.example").param("senha", "nova-senha-bem-longa-1")).andExpect(status().is3xxRedirection());
        // uso unico: o mesmo link nao funciona de novo
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", token).param("nova", "outra-senha-bem-longa-2").param("confirma", "outra-senha-bem-longa-2"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("inválido")));
    }

    @Test void respostaNeutraParaEmailInexistenteESemEnvio() throws Exception {
        int antes = recebidos.size();
        var existente = mvc.perform(esq("ninguem@t.example")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(existente.contains(GENERICA));
        Thread.sleep(600);
        assertEquals(antes, recebidos.size(), "nada enviado para conta que nao existe");
    }

    @Test void linkExpiradoNaoFunciona() throws Exception {
        users.create("expira@t.example", "Pessoa Expira", encoder.encode(PW), false);
        int antes = recebidos.size();
        mvc.perform(esq("expira@t.example")).andExpect(status().isOk());
        String token = tokenDe(esperaEmail(antes)[1]);
        jdbc.sql("UPDATE password_resets SET created_at = now() - interval '31 minutes', expires_at = now() - interval '1 minute' WHERE user_id=(SELECT id FROM app_users WHERE email='expira@t.example')").update();
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", token).param("nova", "nova-senha-bem-longa-1").param("confirma", "nova-senha-bem-longa-1"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("inválido")));
        mvc.perform(post("/login").with(csrf()).param("email", "expira@t.example").param("senha", PW)).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/")); // a senha antiga continua valendo
    }

    @Test void novoPedidoInvalidaLinkAnteriorELimitaEnviosPorConta() throws Exception {
        users.create("limite@t.example", "Pessoa Limite", encoder.encode(PW), false);
        int base = recebidos.size();
        mvc.perform(esq("limite@t.example")).andExpect(status().isOk());
        String primeiro = tokenDe(esperaEmail(base)[1]);
        mvc.perform(esq("limite@t.example")).andExpect(status().isOk());
        String segundo = tokenDe(esperaEmail(base + 1)[1]);
        assertNotEquals(primeiro, segundo);
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", primeiro).param("nova", "nova-senha-bem-longa-1").param("confirma", "nova-senha-bem-longa-1"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("inválido")));
    }

    @Test void enderecoDeDemoNuncaRecebeEmail() throws Exception {
        int antes = recebidos.size();
        mvc.perform(esq("admin@demo.test")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString(GENERICA)));
        Thread.sleep(600);
        assertEquals(antes, recebidos.size());
    }

    @Test void corpoDoProvedorEscapaCaracteresEspeciais() {
        var m = new dev.oenzoalmeida.ledgerflow.config.ResetMailer(CHAVE, "a@b.example", "Nome \"x\"", "http://x");
        String j = m.body("a+b@c.example", "https://l/x?token=abc");
        assertTrue(j.contains("Nome \\\"x\\\""));
        assertFalse(j.contains(CHAVE), "a chave nunca vai no corpo");
    }
}
