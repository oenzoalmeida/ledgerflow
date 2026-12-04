package dev.oenzoalmeida.ledgerflow.app;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.oenzoalmeida.ledgerflow.config.DemoSeeder;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Demonstracao publica: identidade protegida contra visitantes e dados restauraveis. */
@SpringBootTest
@AutoConfigureMockMvc
class DemoPublicaTests {
    static final String PW = "senha-de-teste-123";
    static EmbeddedPostgres pg;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        pg = EmbeddedPostgres.builder().start();
        r.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("ledgerflow.demo.enabled", () -> "true");
        r.add("ledgerflow.demo.public", () -> "true");
        r.add("ledgerflow.jobs.worker", () -> "false");
        r.add("ledgerflow.demo.password", () -> PW);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired DemoSeeder seeder;

    MockHttpSession login(String email) throws Exception {
        MvcResult r = mvc.perform(post("/login").with(csrf()).param("email", email).param("senha", PW)).andReturn();
        assertEquals(302, r.getResponse().getStatus(), "login de " + email);
        return (MockHttpSession) r.getRequest().getSession(false);
    }
    long count(String sql) { return jdbc.sql(sql).query(Long.class).single(); }

    @Test void visitanteNaoTrocaSenhaNemMexeNaEquipe() throws Exception {
        long org = count("SELECT id FROM organizations WHERE name LIKE 'Nexo%'");
        var admin = login("admin@demo.test");
        mvc.perform(get("/conta").session(admin)).andExpect(status().isOk());
        mvc.perform(post("/conta/senha").with(csrf()).session(admin).param("atual", PW).param("nova", "outra-senha-456789").param("confirma", "outra-senha-456789"))
                .andExpect(status().isForbidden());
        long analista = count("SELECT id FROM app_users WHERE email='analista@demo.test'");
        mvc.perform(post("/app/" + org + "/equipe/" + analista + "/remover").with(csrf()).session(admin)).andExpect(status().isForbidden());
        mvc.perform(post("/app/" + org + "/equipe/" + analista + "/redefinir").with(csrf()).session(admin)).andExpect(status().isForbidden());
        mvc.perform(post("/app/" + org + "/configuracoes/organizacao").with(csrf()).session(admin).param("nome", "x")).andExpect(status().isForbidden());
        var plat = login("plataforma@demo.test");
        mvc.perform(post("/plataforma/usuarios/" + analista).with(csrf()).session(plat).param("nome", "x").param("email", "x@demo.test")).andExpect(status().isForbidden());
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", "x").param("senha", "abcdefghijkl1").param("confirma", "abcdefghijkl1")).andExpect(status().isForbidden());
        login("analista@demo.test");
        assertEquals(1, count("SELECT count(*) FROM app_users WHERE email='analista@demo.test' AND active"));
    }

    @Test void resetRestauraDadosEContasOriginais() throws Exception {
        long entradas = count("SELECT count(*) FROM journal_entries");
        long contas = count("SELECT count(*) FROM accounts");
        jdbc.sql("INSERT INTO organizations(name) VALUES ('Vandalo SA')").update();
        jdbc.sql("UPDATE app_users SET active=false, name='hackeado' WHERE email='admin@demo.test'").update();
        jdbc.sql("UPDATE app_users SET password_hash='x' WHERE email='analista@demo.test'").update();
        jdbc.sql("DELETE FROM memberships WHERE user_id=(SELECT id FROM app_users WHERE email='auditor@demo.test')").update();
        seeder.resetAndSeed();
        assertEquals(0, count("SELECT count(*) FROM organizations WHERE name LIKE 'Vandalo%'"));
        assertEquals(entradas, count("SELECT count(*) FROM journal_entries"));
        assertEquals(contas, count("SELECT count(*) FROM accounts"));
        assertEquals(1, count("SELECT count(*) FROM memberships m JOIN app_users u ON u.id=m.user_id WHERE u.email='auditor@demo.test'"));
        for (String e : new String[] { "admin@demo.test", "analista@demo.test", "auditor@demo.test", "plataforma@demo.test" }) login(e);
    }
}
