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

    // ---- rodada 2: isolamento, permissoes, entradas hostis, estorno, fila e configuracao

    @Test void outraOrganizacaoNaoEnxergaDadosAlheios() throws Exception {
        long outra = jdbc.sql("INSERT INTO organizations(name) VALUES (:n) RETURNING id").param("n", "Outra " + System.nanoTime()).query(Long.class).single();
        var s = login("analista@demo.test");
        for (String p : new String[] { "painel", "razao", "extrato", "contas", "processamentos", "configuracoes", "relatorios/razao-conta" })
            mvc.perform(get("/app/" + outra + "/" + p).session(s)).andExpect(status().isNotFound());
        mvc.perform(post("/app/" + outra + "/contas").session(s).with(csrf()).param("codigo", "9").param("nome", "x").param("tipo", "ASSET")).andExpect(status().isNotFound());
    }

    @Test void postDeContaSemCsrfEhRecusado() throws Exception {
        var s = login("admin@demo.test");
        mvc.perform(post("/app/" + org() + "/contas").session(s).param("codigo", "7.7").param("nome", "x").param("tipo", "ASSET")).andExpect(status().isForbidden());
    }

    @Test void somenteAdminCriaContaEDuplicadaEhRecusada() throws Exception {
        long o = org();
        mvc.perform(post("/app/" + o + "/contas").session(login("analista@demo.test")).with(csrf()).param("codigo", "7.7.01").param("nome", "Nova").param("tipo", "ASSET")).andExpect(status().isForbidden());
        var a = login("admin@demo.test");
        mvc.perform(post("/app/" + o + "/contas").session(a).with(csrf()).param("codigo", "7.7.01").param("nome", "Caixa Extra").param("tipo", "ASSET").param("bancaria", "true")).andExpect(status().is3xxRedirection());
        assertEquals(1, jdbc.sql("SELECT count(*) FROM accounts WHERE organization_id=:o AND code='7.7.01' AND bank_account").param("o", o).query(Long.class).single());
        var r = mvc.perform(post("/app/" + o + "/contas").session(a).with(csrf()).param("codigo", "7.7.01").param("nome", "Outra").param("tipo", "ASSET")).andExpect(status().is3xxRedirection()).andReturn();
        assertEquals("Já existe uma conta com o código 7.7.01 nesta organização.", r.getFlashMap().get("erro"));
        var inv = mvc.perform(post("/app/" + o + "/contas").session(a).with(csrf()).param("codigo", "<script>").param("nome", "x").param("tipo", "ASSET")).andReturn();
        assertNotNull(inv.getFlashMap().get("erro"));
    }

    @Test void buscaComCoringasEAspasNaoQuebraNemVazaOutraOrganizacao() throws Exception {
        var s = login("admin@demo.test");
        long o = org();
        for (String q : new String[] { "%", "_", "' OR 1=1 --", "\\", "a'; DROP TABLE accounts; --" })
            mvc.perform(get("/app/" + o + "/razao").session(s).param("busca", q)).andExpect(status().isOk());
        mvc.perform(get("/app/" + o + "/razao").session(s).param("busca", "%")).andExpect(content().string(org.hamcrest.Matchers.containsString("Nenhum lançamento encontrado")));
        assertTrue(jdbc.sql("SELECT count(*) FROM accounts").query(Long.class).single() > 0);
        mvc.perform(get("/app/" + o + "/razao").session(s).param("de", "lixo").param("pagina", "-5").param("conta", "999999")).andExpect(status().isOk());
    }

    @Test void estornoZeraOEfeitoEImpedeEstornarDeNovo() throws Exception {
        var s = login("analista@demo.test");
        long o = org();
        long d = jdbc.sql("SELECT id FROM accounts WHERE organization_id=:o AND code='1.1.01'").param("o", o).query(Long.class).single();
        long c = jdbc.sql("SELECT id FROM accounts WHERE organization_id=:o AND code <> '1.1.01' LIMIT 1").param("o", o).query(Long.class).single();
        mvc.perform(post("/app/" + o + "/lancamentos").session(s).with(csrf()).param("chave", "est-1").param("data", "2026-12-01").param("descricao", "Teste estorno")
                .param("debito", String.valueOf(d)).param("credito", String.valueOf(c)).param("valor", "10,00")).andExpect(status().is3xxRedirection());
        // repetir o mesmo envio nao duplica
        mvc.perform(post("/app/" + o + "/lancamentos").session(s).with(csrf()).param("chave", "est-1").param("data", "2026-12-01").param("descricao", "Teste estorno")
                .param("debito", String.valueOf(d)).param("credito", String.valueOf(c)).param("valor", "10,00")).andExpect(status().is3xxRedirection());
        assertEquals(1, jdbc.sql("SELECT count(*) FROM journal_entries WHERE organization_id=:o AND description='Teste estorno'").param("o", o).query(Long.class).single());
        long id = jdbc.sql("SELECT id FROM journal_entries WHERE organization_id=:o AND description='Teste estorno'").param("o", o).query(Long.class).single();
        mvc.perform(post("/app/" + o + "/lancamentos/" + id + "/estorno").session(s).with(csrf()).param("chave", "r1")).andExpect(status().is3xxRedirection());
        var again = mvc.perform(post("/app/" + o + "/lancamentos/" + id + "/estorno").session(s).with(csrf()).param("chave", "r2")).andReturn();
        assertEquals(1, jdbc.sql("SELECT count(*) FROM journal_entries WHERE organization_id=:o AND reversal_of_id=:i").param("o", o).param("i", id).query(Long.class).single(), "so um estorno por lancamento");
        assertNotNull(again.getFlashMap().get("erro"));
        // soma de debitos == soma de creditos em toda a organizacao
        assertEquals(0, jdbc.sql("SELECT COALESCE(SUM(CASE side WHEN 'D' THEN amount ELSE -amount END),0) FROM journal_lines WHERE organization_id=:o").param("o", o).query(java.math.BigDecimal.class).single().signum());
    }

    @Test void uploadHostilEhRecusadoSemGravarNada() throws Exception {
        var s = login("analista@demo.test");
        long o = org();
        long antes = jdbc.sql("SELECT count(*) FROM bank_transactions WHERE organization_id=:o").param("o", o).query(Long.class).single();
        byte[] grande = new byte[3 * 1024 * 1024];
        java.util.Arrays.fill(grande, (byte) 'a');
        for (var f : new MockMultipartFile[] {
                new MockMultipartFile("arquivo", "../../etc/passwd.csv", "text/csv", "isto nao e extrato".getBytes(StandardCharsets.UTF_8)),
                new MockMultipartFile("arquivo", "grande.csv", "text/csv", grande),
                new MockMultipartFile("arquivo", "vazio.csv", "text/csv", new byte[0]),
                new MockMultipartFile("arquivo", "x.csv", "text/csv", "data;valor;descricao\n01/01/2026;=1+1;=cmd|' /C calc'!A0\n".getBytes(StandardCharsets.UTF_8)) }) {
            mvc.perform(multipart("/app/" + o + "/importar/previa").file(f).session(s).with(csrf())).andExpect(r -> assertTrue(r.getResponse().getStatus() < 500, "status " + r.getResponse().getStatus()));
        }
        assertEquals(antes, jdbc.sql("SELECT count(*) FROM bank_transactions WHERE organization_id=:o").param("o", o).query(Long.class).single());
    }

    @Test void importacaoViaFilaEhIdempotenteEVisivelEmProcessamentos() throws Exception {
        var s = login("analista@demo.test");
        long o = org();
        String csv = "data;valor;descricao;referencia\n21/12/2026;-11,11;Fila A;FA-1\n22/12/2026;22,22;Fila B;FB-1\n";
        var f = new MockMultipartFile("arquivo", "fila.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < 2; i++) {
            String html = mvc.perform(multipart("/app/" + o + "/importar/previa").file(f).session(s).with(csrf())).andReturn().getResponse().getContentAsString();
            var m = java.util.regex.Pattern.compile("name=\"token\" value=\"([^\"]+)\"").matcher(html);
            if (!m.find()) break;
            mvc.perform(post("/app/" + o + "/importar/confirmar").session(s).with(csrf()).param("token", m.group(1))).andExpect(status().is3xxRedirection());
        }
        jobs.drain(20);
        jobs.drain(20);
        assertEquals(1, jdbc.sql("SELECT count(*) FROM jobs WHERE organization_id=:o AND kind='IMPORT_STATEMENT' AND status='SUCCEEDED' AND params->>'arquivo'='fila.csv'").param("o", o).query(Long.class).single());
        assertEquals(2, jdbc.sql("SELECT count(*) FROM bank_transactions WHERE organization_id=:o AND description LIKE 'Fila %'").param("o", o).query(Long.class).single());
        mvc.perform(get("/app/" + o + "/processamentos").session(s)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("Importação de extrato")));
    }

    @Test void configuracaoDeConciliacaoValidaEPersiste() throws Exception {
        long o = org();
        var a = login("admin@demo.test");
        mvc.perform(post("/app/" + o + "/configuracoes/conciliacao").session(login("analista@demo.test")).with(csrf()).param("janela", "5").param("limiar", "0,95").param("minimo", "0,6").param("margem", "0,1")).andExpect(status().isForbidden());
        var bad = mvc.perform(post("/app/" + o + "/configuracoes/conciliacao").session(a).with(csrf()).param("janela", "99").param("limiar", "0,95").param("minimo", "0,6").param("margem", "0,1")).andReturn();
        assertNotNull(bad.getFlashMap().get("erro"));
        var bad2 = mvc.perform(post("/app/" + o + "/configuracoes/conciliacao").session(a).with(csrf()).param("janela", "5").param("limiar", "abc").param("minimo", "0,6").param("margem", "0,1")).andExpect(r -> assertTrue(r.getResponse().getStatus() < 500)).andReturn();
        mvc.perform(post("/app/" + o + "/configuracoes/conciliacao").session(a).with(csrf()).param("janela", "5").param("limiar", "0,95").param("minimo", "0,6").param("margem", "0,1")).andExpect(status().is3xxRedirection());
        assertEquals(5, jdbc.sql("SELECT window_days FROM reconciliation_settings WHERE organization_id=:o").param("o", o).query(Integer.class).single());
        mvc.perform(post("/app/" + o + "/configuracoes/conciliacao").session(a).with(csrf()).param("janela", "3").param("limiar", "0,90").param("minimo", "0,50").param("margem", "0,05"));
    }

    @Test void ultimoAdminNaoPodeSerRebaixadoNemRemovido() throws Exception {
        long o = org();
        var a = login("admin@demo.test");
        long uid = jdbc.sql("SELECT id FROM app_users WHERE email='admin@demo.test'").query(Long.class).single();
        var r1 = mvc.perform(post("/app/" + o + "/equipe/" + uid).session(a).with(csrf()).param("papel", "AUDITOR")).andReturn();
        assertNotNull(r1.getFlashMap().get("erro"));
        var r2 = mvc.perform(post("/app/" + o + "/equipe/" + uid + "/remover").session(a).with(csrf())).andReturn();
        assertNotNull(r2.getFlashMap().get("erro"));
        assertEquals("ORG_ADMIN", jdbc.sql("SELECT role FROM memberships WHERE user_id=:u AND organization_id=:o").param("u", uid).param("o", o).query(String.class).single());
    }

    @Test void cabecalhosDeSegurancaEErrosSemDetalhesInternos() throws Exception {
        var s = login("admin@demo.test");
        var r = mvc.perform(get("/app/" + org() + "/painel").session(s)).andReturn().getResponse();
        assertNotNull(r.getHeader("Content-Security-Policy"));
        assertTrue(r.getHeader("Content-Security-Policy").contains("script-src 'self'"));
        assertEquals("nosniff", r.getHeader("X-Content-Type-Options"));
        String body = mvc.perform(get("/app/999999999/painel").session(s)).andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("Exception") || body.contains("at dev.oenzoalmeida"));
    }
}
