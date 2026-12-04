package dev.oenzoalmeida.ledgerflow.app;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class AppFlowTests {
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
    @Autowired dev.oenzoalmeida.ledgerflow.jobs.JobService jobs;

    long org() { return jdbc.sql("SELECT id FROM organizations WHERE name LIKE 'Padaria%'").query(Long.class).single(); }

    MockHttpSession login(String email) throws Exception {
        MvcResult r = mvc.perform(post("/login").with(csrf()).param("email", email).param("senha", PW)).andReturn();
        assertEquals(302, r.getResponse().getStatus(), "login de " + email);
        return (MockHttpSession) r.getRequest().getSession(false);
    }

    @Test void anonimoVaiParaLogin() throws Exception {
        mvc.perform(get("/app/" + org() + "/painel")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/login")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Entrar")));
    }

    @Test void postSemCsrfEhRecusado() throws Exception {
        mvc.perform(post("/login").param("email", "admin@demo.test").param("senha", PW)).andExpect(status().isForbidden());
    }

    @Test void senhaErradaNaoEntra() throws Exception {
        mvc.perform(post("/login").with(csrf()).param("email", "admin@demo.test").param("senha", "errada-errada-1"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login?erro"));
    }

    @Test void telasRenderizamParaAnalista() throws Exception {
        var s = login("analista@demo.test");
        long o = org();
        for (String p : new String[] { "painel", "razao", "extrato", "importar", "conciliacao", "divergencias", "relatorios", "auditoria", "lancamentos/novo", "contas", "processamentos", "configuracoes", "relatorios/razao-conta" }) {
            mvc.perform(get("/app/" + o + "/" + p).session(s)).andExpect(status().isOk());
        }
        mvc.perform(get("/app/" + o + "/painel").session(s)).andExpect(content().string(org.hamcrest.Matchers.containsString("Saldo nas contas bancárias")));
        mvc.perform(get("/app/" + o + "/equipe").session(s)).andExpect(status().isForbidden());
    }

    @Test void auditorSoLe() throws Exception {
        var s = login("auditor@demo.test");
        long o = org();
        mvc.perform(get("/app/" + o + "/razao").session(s)).andExpect(status().isOk());
        mvc.perform(get("/app/" + o + "/lancamentos/novo").session(s)).andExpect(status().isForbidden());
        mvc.perform(post("/app/" + o + "/conciliacao/automatica").session(s).with(csrf()).param("chave", "t-" + System.nanoTime())).andExpect(status().isForbidden());
    }

    @Test void adminDaPlataformaNaoLeRazaoSemVinculo() throws Exception {
        var s = login("plataforma@demo.test");
        mvc.perform(get("/app/" + org() + "/razao").session(s)).andExpect(status().isNotFound());
        mvc.perform(get("/plataforma").session(s)).andExpect(status().isOk());
    }

    @Test void membroNaoAcessaPlataforma() throws Exception {
        mvc.perform(get("/plataforma").session(login("admin@demo.test"))).andExpect(status().isForbidden());
    }

    @Test void importacaoCsvComPreviaEDeduplicacao() throws Exception {
        var s = login("analista@demo.test");
        long o = org();
        String csv = "data;valor;descricao;referencia\n05/12/2026;-120,00;Energia;EN-1\n06/12/2026;300,00;Venda;V-9\n";
        var f = new MockMultipartFile("arquivo", "ext.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        MvcResult r = mvc.perform(multipart("/app/" + o + "/importar/previa").file(f).session(s).with(csrf())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Confirmar importação"))).andReturn();
        String html = r.getResponse().getContentAsString();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("name=\"token\" value=\"([^\"]+)\"").matcher(html);
        assertTrue(m.find());
        long antes = jdbc.sql("SELECT count(*) FROM bank_transactions WHERE organization_id=:o").param("o", o).query(Long.class).single();
        mvc.perform(post("/app/" + o + "/importar/confirmar").session(s).with(csrf()).param("token", m.group(1))).andExpect(status().is3xxRedirection());
        jobs.drain(20);
        long depois = jdbc.sql("SELECT count(*) FROM bank_transactions WHERE organization_id=:o").param("o", o).query(Long.class).single();
        assertEquals(antes + 2, depois);
        // mesmo arquivo de novo: prévia avisa e nada novo entra
        mvc.perform(multipart("/app/" + o + "/importar/previa").file(f).session(s).with(csrf())).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("já foi importado")));
    }

    @Test void csvDoBalanceteNeutralizaFormula() throws Exception {
        var s = login("admin@demo.test");
        long o = org();
        jdbc.sql("INSERT INTO accounts(organization_id, code, name, type) VALUES (:o,'9.9.99','=HYPERLINK(\"x\")','ASSET')").param("o", o).update();
        String body = mvc.perform(get("/app/" + o + "/relatorios/balancete.csv").session(s)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(body.contains(";=HYPERLINK") || body.contains(",=HYPERLINK") || body.contains("\"=HYPERLINK"), body);
        assertTrue(body.contains("'=HYPERLINK") || body.contains("HYPERLINK"));
    }

    @Test void conciliacaoAutomaticaConfirmaParesSemAmbiguidade() throws Exception {
        var s = login("analista@demo.test");
        long o = org();
        mvc.perform(post("/app/" + o + "/conciliacao/automatica").session(s).with(csrf()).param("chave", "t-" + System.nanoTime())).andExpect(status().is3xxRedirection());
        jobs.drain(20);
        long n = jdbc.sql("SELECT count(*) FROM reconciliation_matches WHERE organization_id=:o").param("o", o).query(Long.class).single();
        assertTrue(n >= 1, "esperava ao menos um par conciliado, obteve " + n);
        mvc.perform(get("/app/" + o + "/divergencias").session(s)).andExpect(status().isOk());
    }

    @Test void limiteDeTentativasBloqueia() throws Exception {
        for (int i = 0; i < 7; i++) mvc.perform(post("/login").with(csrf()).param("email", "limite@demo.test").param("senha", "x-x-x-x-x-x-x").with(r -> { r.setRemoteAddr("10.9.9.9"); return r; }));
        MvcResult r = mvc.perform(post("/login").with(csrf()).param("email", "limite@demo.test").param("senha", PW).with(x -> { x.setRemoteAddr("10.9.9.9"); return x; })).andReturn();
        assertTrue(String.valueOf(r.getResponse().getRedirectedUrl()).contains("login?"), "deveria voltar ao login");
        assertFalse(String.valueOf(r.getResponse().getRedirectedUrl()).equals("/"));
    }
}
