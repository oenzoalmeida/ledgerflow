package dev.oenzoalmeida.ledgerflow.app;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.oenzoalmeida.ledgerflow.auth.Role;
import dev.oenzoalmeida.ledgerflow.auth.UserStore;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Auditoria v4, item 02 (convites com aceite) e itens 02/10 (redefinicao exclusiva do titular,
 * sem link baseado no cabecalho Host).
 */
@SpringBootTest
@AutoConfigureMockMvc
class InviteESelfResetTests {
    static final String PW = "senha-de-teste-123";
    static EmbeddedPostgres pg;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        pg = EmbeddedPostgres.builder().start();
        r.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("ledgerflow.demo.enabled", () -> "true");
        r.add("ledgerflow.jobs.worker", () -> "false");
        r.add("ledgerflow.demo.password", () -> PW);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired UserStore users;
    @Autowired PasswordEncoder encoder;

    long org() { return jdbc.sql("SELECT id FROM organizations WHERE name LIKE 'Nexo%'").query(Long.class).single(); }

    MockHttpSession login(String email, String pw) throws Exception {
        MvcResult r = mvc.perform(post("/login").with(csrf()).param("email", email).param("senha", pw)).andReturn();
        assertEquals(302, r.getResponse().getStatus(), "login de " + email);
        return (MockHttpSession) r.getRequest().getSession(false);
    }

    long criaUsuario(String email) {
        return users.create(email, "Pessoa Teste", encoder.encode(PW), false);
    }

    long convida(String email) throws Exception {
        var admin = login("admin@demo.test", PW);
        mvc.perform(post("/app/" + org() + "/equipe").with(csrf()).session(admin).param("email", email).param("papel", "ANALYST"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/app/" + org() + "/equipe"));
        long uid = jdbc.sql("SELECT id FROM app_users WHERE email=?").param(email).query(Long.class).single();
        var pendentes = users.pendingInvitesForUser(uid);
        assertEquals(1, pendentes.size(), "um convite pendente para " + email);
        return pendentes.get(0).id();
    }

    // ---- item 02: entrar numa organizacao exige aceite do titular ----

    @Test void conviteNaoCriaVinculoAteAceite() throws Exception {
        long uid = criaUsuario("convite-aceite@t.test");
        long o = org();
        long convite = convida("convite-aceite@t.test");
        assertTrue(users.roleIn(uid, o).isEmpty(), "antes do aceite, sem vinculo");

        var sessao = login("convite-aceite@t.test", PW);
        mvc.perform(get("/convites").session(sessao)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Nexo")));
        mvc.perform(post("/convites/" + convite + "/aceitar").with(csrf()).session(sessao))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/convites"));
        assertEquals(Role.ANALYST, users.roleIn(uid, o).orElseThrow());
    }

    @Test void recusaNaoCriaVinculo() throws Exception {
        long uid = criaUsuario("convite-recusa@t.test");
        long convite = convida("convite-recusa@t.test");
        var sessao = login("convite-recusa@t.test", PW);
        mvc.perform(post("/convites/" + convite + "/recusar").with(csrf()).session(sessao))
                .andExpect(status().is3xxRedirection());
        assertTrue(users.roleIn(uid, org()).isEmpty());
        assertTrue(users.pendingInvitesForUser(uid).isEmpty());
    }

    @Test void titularNaoAceitaConviteDeOutro() throws Exception {
        criaUsuario("convite-dono@t.test");
        long outro = criaUsuario("convite-outro@t.test");
        long convite = convida("convite-dono@t.test");
        var sessao = login("convite-outro@t.test", PW);
        mvc.perform(post("/convites/" + convite + "/aceitar").with(csrf()).session(sessao))
                .andExpect(status().is3xxRedirection());
        assertTrue(users.roleIn(outro, org()).isEmpty(), "aceitar convite alheio nao cria vinculo");
        assertEquals(1, users.pendingInvitesForUser(jdbc.sql("SELECT id FROM app_users WHERE email='convite-dono@t.test'").query(Long.class).single()).size(), "convite continua pendente para o titular");
    }

    // ---- item 02: endpoints administrativos de redefinicao removidos ----

    @Test void adminsNaoGeramMaisLinksDeRedefinicao() throws Exception {
        var admin = login("admin@demo.test", PW);
        long analista = jdbc.sql("SELECT id FROM app_users WHERE email='analista@demo.test'").query(Long.class).single();
        mvc.perform(post("/app/" + org() + "/equipe/" + analista + "/redefinir").with(csrf()).session(admin))
                .andExpect(status().isNotFound());
        var plat = login("plataforma@demo.test", PW);
        mvc.perform(post("/plataforma/usuarios/" + analista + "/redefinir").with(csrf()).session(plat))
                .andExpect(status().isNotFound());
    }

    // ---- itens 02/10: redefinicao exclusiva do titular, link sem Host ----

    @Test void autoRedefinicaoFluxoCompleto() throws Exception {
        criaUsuario("reset@t.test");
        var sessao = login("reset@t.test", PW);

        MvcResult r = mvc.perform(post("/conta/redefinir-link").with(csrf()).session(sessao).header("Host", "host-maligno.example"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/conta")).andReturn();
        Object link = r.getFlashMap().get("link");
        assertNotNull(link, "link gerado na conta do titular");
        String url = link.toString();
        assertTrue(url.startsWith("/redefinir-senha?token="), "link relativo, sem origem do Host: " + url);
        assertFalse(url.contains("host-maligno"), "origem nunca vem do cabecalho Host");
        String token = url.substring(url.indexOf("token=") + 6);

        mvc.perform(get("/redefinir-senha").param("token", token)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Nova senha")));

        String nova = "nova-senha-forte-456";
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", token).param("nova", nova).param("confirma", nova))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login?senhaAlterada"));

        mvc.perform(get("/conta").session(sessao)).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?sessaoEncerrada"));

        // token e de uso unico
        MvcResult reuso = mvc.perform(get("/redefinir-senha").param("token", token)).andExpect(status().isOk()).andReturn();
        assertEquals(Boolean.FALSE, reuso.getModelAndView().getModel().get("valido"), "token consumido nao vale de novo");

        // senha antiga morreu, nova entra
        mvc.perform(post("/login").with(csrf()).param("email", "reset@t.test").param("senha", PW))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login?erro"));
        login("reset@t.test", nova);
    }

    @Test void falhaAoGravarSenhaMantemLinkValido() {
        long uid = criaUsuario("reset-rollback@t.test");
        String tokenHash = "a".repeat(64);
        users.issueReset(uid, uid, tokenHash, Duration.ofMinutes(30));
        var before = users.findById(uid).orElseThrow().passwordHash();

        // A coluna password_hash é NOT NULL: força falha após o consumo do link.
        assertThrows(DataIntegrityViolationException.class, () -> users.resetPassword(tokenHash, null));
        assertEquals(before, users.findById(uid).orElseThrow().passwordHash());
        assertEquals(uid, users.resetOwner(tokenHash).orElseThrow().longValue());

        assertTrue(users.resetPassword(tokenHash, encoder.encode("nova-senha-forte-789")));
        assertTrue(users.resetOwner(tokenHash).isEmpty());
        assertFalse(users.resetPassword(tokenHash, encoder.encode(PW)));
    }

    @Test void esqueciSenhaRespostaGenericaERegistraPedido() throws Exception {
        long uid = criaUsuario("esqueci@t.test");
        String generica = "Se o e-mail estiver cadastrado";
        mvc.perform(post("/esqueci-senha").with(csrf()).param("email", "esqueci@t.test"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString(generica)));
        mvc.perform(post("/esqueci-senha").with(csrf()).param("email", "nao-existe@t.test"))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString(generica)));
        assertTrue(users.lastResetRequest(uid).isPresent(), "pedido registrado para a conta existente");

        var sessao = login("esqueci@t.test", PW);
        mvc.perform(get("/conta").session(sessao)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("pedido de redefinição em")));
    }
}
