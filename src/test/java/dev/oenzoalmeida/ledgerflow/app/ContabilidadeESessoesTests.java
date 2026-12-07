package dev.oenzoalmeida.ledgerflow.app;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.oenzoalmeida.ledgerflow.reconciliation.ReconciliationService;
import dev.oenzoalmeida.ledgerflow.web.ReportService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.time.LocalDate;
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

/** Rodada 3: lancamento com varias linhas, inativacao, relatorios, senha, usuarios, indicadores e isolamento. */
@SpringBootTest
@AutoConfigureMockMvc
@TestMethodOrder(MethodOrderer.MethodName.class)
class ContabilidadeESessoesTests {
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
    @Autowired ReportService reports;
    @Autowired ReconciliationService recon;

    long org() { return jdbc.sql("SELECT id FROM organizations WHERE name LIKE 'Nexo%'").query(Long.class).single(); }
    long acc(String code) { return jdbc.sql("SELECT id FROM accounts WHERE organization_id=:o AND code=:c").param("o", org()).param("c", code).query(Long.class).single(); }
    long entries() { return jdbc.sql("SELECT count(*) FROM journal_entries WHERE organization_id=:o").param("o", org()).query(Long.class).single(); }
    long uid(String email) { return jdbc.sql("SELECT id FROM app_users WHERE email=:e").param("e", email).query(Long.class).single(); }

    MockHttpSession login(String email, String pw) throws Exception {
        MvcResult r = mvc.perform(post("/login").with(csrf()).param("email", email).param("senha", pw)).andReturn();
        assertEquals("/", r.getResponse().getRedirectedUrl(), "login de " + email);
        return (MockHttpSession) r.getRequest().getSession(false);
    }
    MockHttpSession login(String email) throws Exception { return login(email, PW); }

    org.springframework.test.web.servlet.ResultActions lancar(MockHttpSession s, String chave, String desc, String[][] linhas) throws Exception {
        var rb = post("/app/" + org() + "/lancamentos").session(s).with(csrf()).param("chave", chave).param("data", "2026-11-20").param("descricao", desc);
        for (String[] l : linhas) rb.param("conta", l[0]).param("lado", l[1]).param("valor", l[2]);
        return mvc.perform(rb);
    }

    @Test void a1_lancamentoComTresLinhasEquilibradas() throws Exception {
        var s = login("analista@demo.test"); long antes = entries();
        lancar(s, "t3-a", "Venda com imposto", new String[][] { { "" + acc("1.1.01"), "D", "1.000,00" }, { "" + acc("4.1.01"), "C", "900,00" }, { "" + acc("2.1.02"), "C", "100,00" } })
                .andExpect(status().is3xxRedirection());
        assertEquals(antes + 1, entries());
        assertEquals(3, jdbc.sql("SELECT count(*) FROM journal_lines l JOIN journal_entries e ON e.id=l.entry_id WHERE e.description='Venda com imposto'").query(Long.class).single());
    }

    @Test void a2_desbalanceadoELinhaIncompletaSaoRecusados() throws Exception {
        var s = login("analista@demo.test"); long antes = entries();
        lancar(s, "t3-b", "Desbalanceado", new String[][] { { "" + acc("1.1.01"), "D", "100,00" }, { "" + acc("4.1.01"), "C", "90,00" } })
                .andExpect(status().isOk()).andExpect(content().string(containsString("precisam ser iguais")));
        lancar(s, "t3-c", "Incompleto", new String[][] { { "" + acc("1.1.01"), "D", "" }, { "" + acc("4.1.01"), "C", "10,00" } })
                .andExpect(status().isOk()).andExpect(content().string(containsString("incompleta")));
        lancar(s, "t3-d", "Mesma conta", new String[][] { { "" + acc("1.1.01"), "D", "10,00" }, { "" + acc("1.1.01"), "C", "10,00" } })
                .andExpect(status().isOk());
        assertEquals(antes, entries());
    }

    @Test void a3_envioRepetidoNaoDuplica() throws Exception {
        var s = login("analista@demo.test");
        String[][] l = { { "" + acc("5.1.04"), "D", "5,00" }, { "" + acc("1.1.02"), "C", "5,00" } };
        lancar(s, "t3-rep", "Tarifa repetida", l).andExpect(status().is3xxRedirection());
        long n = entries();
        lancar(s, "t3-rep", "Tarifa repetida", l).andExpect(status().is3xxRedirection());
        assertEquals(n, entries());
    }

    @Test void b1_contaInativaNaoAceitaLancamentoNemNoBanco() throws Exception {
        var adm = login("admin@demo.test"); long tarifa = acc("5.1.04");
        // saldo diferente de zero nao pode inativar
        mvc.perform(post("/app/" + org() + "/contas/" + acc("1.1.01") + "/situacao").session(adm).with(csrf()).param("ativa", "false"))
                .andExpect(status().is3xxRedirection());
        assertTrue(jdbc.sql("SELECT active FROM accounts WHERE id=:i").param("i", acc("1.1.01")).query(Boolean.class).single());
        // conta de saldo zero: cria, usa, zera e inativa
        jdbc.sql("INSERT INTO accounts(organization_id, code, name, type, bank_account) VALUES (:o,'5.9.99','Despesa de teste','EXPENSE',false)").param("o", org()).update();
        long z = acc("5.9.99");
        mvc.perform(post("/app/" + org() + "/contas/" + z + "/situacao").session(adm).with(csrf()).param("ativa", "false")).andExpect(status().is3xxRedirection());
        assertFalse(jdbc.sql("SELECT active FROM accounts WHERE id=:i").param("i", z).query(Boolean.class).single());
        lancar(adm, "t3-in", "Em conta inativa", new String[][] { { "" + z, "D", "1,00" }, { "" + acc("1.1.02"), "C", "1,00" } })
                .andExpect(status().isOk());
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.sql("WITH e AS (INSERT INTO journal_entries(organization_id, posted_on, description, idempotency_key) VALUES (:o, DATE '2026-11-20', 'via sql', 'sql-in') RETURNING id) "
                + "INSERT INTO journal_lines(organization_id, entry_id, account_id, side, amount) SELECT :o, e.id, :a, 'D', 1.00 FROM e").param("o", org()).param("a", z).update());
        // reativa
        mvc.perform(post("/app/" + org() + "/contas/" + z + "/situacao").session(adm).with(csrf()).param("ativa", "true")).andExpect(status().is3xxRedirection());
        assertTrue(jdbc.sql("SELECT active FROM accounts WHERE id=:i").param("i", z).query(Boolean.class).single());
        assertNotEquals(0, tarifa);
    }

    @Test void c1_balancoFechaEDreBateComCsv() throws Exception {
        var b = reports.balance(org(), LocalDate.of(2027, 1, 1));
        assertEquals(0, b.difference().value().signum(), "ativo = passivo + patrimonio liquido");
        var r = reports.income(org(), null, LocalDate.of(2027, 1, 1));
        assertEquals(r.totalRevenue().minus(r.totalExpense()), r.result());
        var s = login("auditor@demo.test");
        String csv = mvc.perform(get("/app/" + org() + "/relatorios/dre.csv").session(s).param("ate", "2027-01-01")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv"))).andReturn().getResponse().getContentAsString();
        assertTrue(csv.contains(r.result().toString()) && csv.contains(r.totalRevenue().toString()));
        mvc.perform(get("/app/" + org() + "/relatorios/dre").session(s).param("ate", "2027-01-01")).andExpect(status().isOk())
                .andExpect(content().string(containsString(dev.oenzoalmeida.ledgerflow.web.Brl.format(r.result()))));
        mvc.perform(get("/app/" + org() + "/relatorios/balanco").session(s)).andExpect(status().isOk()).andExpect(content().string(containsString("O balanço fecha")));
    }

    @Test void c2_balanceteFechaDebitosECreditos() throws Exception {
        var rows = reports.trialBalance(org(), null, LocalDate.of(2027, 1, 1));
        var d = rows.stream().map(ReportService.TrialRow::debits).reduce(dev.oenzoalmeida.ledgerflow.money.Money.ZERO, dev.oenzoalmeida.ledgerflow.money.Money::plus);
        var c = rows.stream().map(ReportService.TrialRow::credits).reduce(dev.oenzoalmeida.ledgerflow.money.Money.ZERO, dev.oenzoalmeida.ledgerflow.money.Money::plus);
        assertEquals(0, d.compareTo(c));
    }

    @Test void c3_periodoInvalidoAvisaNaTelaERecusaNoCsv() throws Exception {
        var s = login("auditor@demo.test");
        mvc.perform(get("/app/" + org() + "/relatorios/dre").session(s).param("de", "2026-12-31").param("ate", "2026-01-01")).andExpect(status().isOk()).andExpect(content().string(containsString("Período inválido")));
        mvc.perform(get("/app/" + org() + "/relatorios/dre.csv").session(s).param("de", "2026-12-31").param("ate", "2026-01-01")).andExpect(status().isBadRequest());
        mvc.perform(get("/app/" + org() + "/relatorios/balancete.csv").session(s).param("de", "lixo")).andExpect(status().isBadRequest());
        mvc.perform(get("/app/" + org() + "/relatorios/balancete.csv").session(s).param("de", "2026-11-01").param("ate", "2026-11-30")).andExpect(status().isOk());
    }

    @Test void d1_outraOrganizacaoNaoEnxergaRelatorios() throws Exception {
        jdbc.sql("INSERT INTO organizations(name) VALUES ('Outra Empresa Ltda')").update();
        long o2 = jdbc.sql("SELECT id FROM organizations WHERE name='Outra Empresa Ltda'").query(Long.class).single();
        var s = login("admin@demo.test");
        for (String p : new String[] { "relatorios", "relatorios/dre", "relatorios/balanco", "relatorios/dre.csv", "relatorios/balancete.csv", "relatorios/balanco.csv" })
            mvc.perform(get("/app/" + o2 + "/" + p).session(s)).andExpect(status().isNotFound());
    }

    @Test void e1_senhaTrocaExigeSenhaAtualEMinimoEDerrubaTodasAsSessoes() throws Exception {
        var s = login("auditor@demo.test");
        var outroAparelho = login("auditor@demo.test");
        mvc.perform(post("/conta/senha").session(s).with(csrf()).param("atual", "errada-errada").param("nova", "nova-senha-longa-1").param("confirma", "nova-senha-longa-1"))
                .andExpect(flash().attribute("erro", containsString("senha atual")));
        mvc.perform(post("/conta/senha").session(s).with(csrf()).param("atual", PW).param("nova", "curta").param("confirma", "curta"))
                .andExpect(flash().attribute("erro", containsString("ao menos 12")));
        mvc.perform(post("/conta/senha").session(s).with(csrf()).param("atual", PW).param("nova", "nova-senha-longa-1").param("confirma", "outra-coisa-longa"))
                .andExpect(flash().attribute("erro", containsString("confirmação")));
        // sessoes ainda validas antes da troca
        mvc.perform(get("/app/" + org() + "/painel").session(outroAparelho)).andExpect(status().isOk());
        mvc.perform(post("/conta/senha").session(s).with(csrf()).param("atual", PW).param("nova", "nova-senha-longa-1").param("confirma", "nova-senha-longa-1"))
                .andExpect(redirectedUrl("/login?senhaAlterada"));
        // a sessao do outro aparelho foi derrubada
        mvc.perform(get("/app/" + org() + "/painel").session(outroAparelho)).andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("/login*"));
        mvc.perform(get("/app/" + org() + "/painel").session(s)).andExpect(status().is3xxRedirection());
        mvc.perform(post("/login").with(csrf()).param("email", "auditor@demo.test").param("senha", PW)).andExpect(redirectedUrl("/login?erro"));
        var s2 = login("auditor@demo.test", "nova-senha-longa-1");
        mvc.perform(post("/conta/senha").session(s2).with(csrf()).param("atual", "nova-senha-longa-1").param("nova", PW).param("confirma", PW)).andExpect(redirectedUrl("/login?senhaAlterada"));
        login("auditor@demo.test");
    }

    @Test void e1b_redefinicaoPorLinkDerrubaSessoesAbertasDoUsuario() throws Exception {
        var adm = login("admin@demo.test"); long alvo = uid("analista@demo.test");
        var sessaoAntiga = login("analista@demo.test");
        mvc.perform(get("/app/" + org() + "/painel").session(sessaoAntiga)).andExpect(status().isOk());
        String link = gerarLink(sessaoAntiga, "/conta/redefinir-link");
        String token = link.substring(link.indexOf("token=") + 6);
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", token).param("nova", "senha-redefinida-77").param("confirma", "senha-redefinida-77")).andExpect(redirectedUrl("/login?senhaAlterada"));
        mvc.perform(get("/app/" + org() + "/painel").session(sessaoAntiga)).andExpect(status().is3xxRedirection());
        // outro usuario nao foi afetado
        mvc.perform(get("/app/" + org() + "/painel").session(adm)).andExpect(status().isOk());
        jdbc.sql("UPDATE app_users SET password_hash=(SELECT password_hash FROM app_users WHERE email='auditor@demo.test') WHERE id=:u").param("u", alvo).update();
    }

    @Test void e1c_contaDesativadaPerdeASessao() throws Exception {
        var plat = login("plataforma@demo.test"); long aud = uid("auditor@demo.test");
        var s = login("auditor@demo.test");
        mvc.perform(get("/app/" + org() + "/painel").session(s)).andExpect(status().isOk());
        mvc.perform(post("/plataforma/usuarios/" + aud).session(plat).with(csrf()).param("nome", "Rita Auditora").param("email", "auditor@demo.test")).andExpect(flash().attribute("ok", containsString("atualizado")));
        mvc.perform(get("/app/" + org() + "/painel").session(s)).andExpect(status().is3xxRedirection());
        mvc.perform(post("/plataforma/usuarios/" + aud).session(plat).with(csrf()).param("nome", "Rita Auditora").param("email", "auditor@demo.test").param("ativo", "1")).andExpect(flash().attribute("ok", containsString("atualizado")));
        login("auditor@demo.test");
    }

    @Test void e1d_datasNoPadraoBrasileiroNosFormularios() throws Exception {
        var s = login("analista@demo.test");
        String html = mvc.perform(get("/app/" + org() + "/lancamentos/novo").session(s)).andReturn().getResponse().getContentAsString();
        assertTrue(html.matches("(?s).*name=\"data\"[^>]*placeholder=\"dd/mm/aaaa\".*"), "campo de data em texto com dd/mm/aaaa");
        assertFalse(html.contains("type=\"date\""));
        assertTrue(html.matches("(?s).*value=\"\\d{2}/\\d{2}/\\d{4}\".*"));
        for (String p : new String[] { "relatorios", "relatorios/dre", "relatorios/balanco", "extrato", "razao", "auditoria", "relatorios/razao-conta" })
            assertFalse(mvc.perform(get("/app/" + org() + "/" + p).session(s)).andReturn().getResponse().getContentAsString().contains("type=\"date\""), p);
        long n = entries();
        var rb = post("/app/" + org() + "/lancamentos").session(s).with(csrf()).param("chave", "t3-br2").param("data", "05/11/2026").param("descricao", "Data BR").param("conta", "" + acc("1.1.01")).param("lado", "D").param("valor", "7,00").param("conta", "" + acc("4.1.01")).param("lado", "C").param("valor", "7,00");
        mvc.perform(rb).andExpect(status().is3xxRedirection());
        assertEquals("2026-11-05", jdbc.sql("SELECT posted_on::text FROM journal_entries WHERE description='Data BR'").query(String.class).single());
        mvc.perform(get("/app/" + org() + "/relatorios/dre").session(s).param("de", "01/11/2026").param("ate", "30/11/2026")).andExpect(status().isOk()).andExpect(content().string(containsString("de 01/11/2026 a 30/11/2026")));
        mvc.perform(get("/app/" + org() + "/relatorios/dre").session(s).param("de", "31/02/2026")).andExpect(content().string(containsString("Período inválido")));
    }

    String gerarLink(MockHttpSession s, String url) throws Exception {
        MvcResult r = mvc.perform(post(url).session(s).with(csrf())).andExpect(status().is3xxRedirection()).andReturn();
        Object link = r.getFlashMap().get("link");
        return link == null ? null : link.toString();
    }

    @Test void e2_linkDeRedefinicaoUsoUnicoHashEExpiracao() throws Exception {
        long alvo = uid("analista@demo.test");
        var titular = login("analista@demo.test");
        String link = gerarLink(titular, "/conta/redefinir-link");
        assertNotNull(link);
        String token = link.substring(link.indexOf("token=") + 6);
        assertEquals(0, jdbc.sql("SELECT count(*) FROM password_resets WHERE token_hash=:t").param("t", token).query(Long.class).single(), "o token puro nao pode estar no banco");
        assertEquals(1, jdbc.sql("SELECT count(*) FROM password_resets WHERE user_id=:u AND used_at IS NULL AND expires_at <= now() + interval '31 minutes'").param("u", alvo).query(Long.class).single());
        mvc.perform(get("/redefinir-senha").param("token", token)).andExpect(status().isOk()).andExpect(content().string(containsString("Escolha a nova senha")));
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", token).param("nova", "curta").param("confirma", "curta")).andExpect(status().isOk()).andExpect(content().string(containsString("ao menos 12")));
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", token).param("nova", "senha-redefinida-12").param("confirma", "senha-redefinida-12")).andExpect(redirectedUrl("/login?senhaAlterada"));
        var titular2 = login("analista@demo.test", "senha-redefinida-12");
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", token).param("nova", "outra-senha-qualquer-1").param("confirma", "outra-senha-qualquer-1")).andExpect(status().isOk()).andExpect(content().string(containsString("inválido ou vencido")));
        // expiracao
        String l2 = gerarLink(titular2, "/conta/redefinir-link");
        String t2 = l2.substring(l2.indexOf("token=") + 6);
        jdbc.sql("UPDATE password_resets SET created_at=now() - interval '2 hours', expires_at=now() - interval '1 hour' WHERE used_at IS NULL AND user_id=:u").param("u", alvo).update();
        mvc.perform(get("/redefinir-senha").param("token", t2)).andExpect(content().string(containsString("inválido ou vencido")));
        mvc.perform(post("/redefinir-senha").with(csrf()).param("token", t2).param("nova", "terceira-senha-longa-1").param("confirma", "terceira-senha-longa-1")).andExpect(content().string(containsString("inválido ou vencido")));
        // volta a senha original
        jdbc.sql("UPDATE app_users SET password_hash=(SELECT password_hash FROM app_users WHERE email='auditor@demo.test') WHERE id=:u").param("u", alvo).update();
    }

    @Test void e3_quemPodeGerarLink() throws Exception {
        // auditoria v4, item 02: so o titular gera o proprio link. Os endpoints administrativos foram removidos.
        var analista = login("analista@demo.test");
        mvc.perform(post("/app/" + org() + "/equipe/" + uid("auditor@demo.test") + "/redefinir").session(analista).with(csrf())).andExpect(status().isNotFound());
        var adm = login("admin@demo.test");
        mvc.perform(post("/app/" + org() + "/equipe/" + uid("auditor@demo.test") + "/redefinir").session(adm).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post("/plataforma/usuarios/" + uid("auditor@demo.test") + "/redefinir").session(adm).with(csrf())).andExpect(status().isForbidden());
        var plat = login("plataforma@demo.test");
        mvc.perform(post("/plataforma/usuarios/" + uid("auditor@demo.test") + "/redefinir").session(plat).with(csrf())).andExpect(status().isNotFound());
        // o titular, autenticado, gera o proprio
        assertNotNull(gerarLink(analista, "/conta/redefinir-link"), "titular gera o proprio link");
        // anonimo nao
        mvc.perform(post("/conta/redefinir-link").with(csrf())).andExpect(status().is3xxRedirection()).andExpect(redirectedUrlPattern("/login*"));
    }

    @Test void e4_edicaoDeUsuariosRespeitaPermissoes() throws Exception {
        var adm = login("admin@demo.test"); long aud = uid("auditor@demo.test");
        mvc.perform(post("/app/" + org() + "/equipe/" + aud + "/nome").session(adm).with(csrf()).param("nome", "Rita Auditora Sênior")).andExpect(flash().attribute("ok", containsString("Nome atualizado")));
        assertEquals("Rita Auditora Sênior", jdbc.sql("SELECT name FROM app_users WHERE id=:i").param("i", aud).query(String.class).single());
        mvc.perform(post("/app/" + org() + "/equipe/" + uid("plataforma@demo.test") + "/nome").session(adm).with(csrf()).param("nome", "X")).andExpect(flash().attributeExists("erro"));
        var analista = login("analista@demo.test");
        mvc.perform(post("/app/" + org() + "/equipe/" + aud + "/nome").session(analista).with(csrf()).param("nome", "Y")).andExpect(status().isForbidden());
        // ultimo administrador
        mvc.perform(post("/app/" + org() + "/equipe/" + uid("admin@demo.test")).session(adm).with(csrf()).param("papel", "AUDITOR")).andExpect(flash().attribute("erro", containsString("ao menos um administrador")));
        // plataforma edita; admin da org nao
        var plat = login("plataforma@demo.test");
        mvc.perform(post("/plataforma/usuarios/" + aud).session(plat).with(csrf()).param("nome", "Rita Auditora").param("email", "auditor@demo.test").param("ativo", "1")).andExpect(flash().attribute("ok", containsString("atualizado")));
        mvc.perform(post("/plataforma/usuarios/" + aud).session(adm).with(csrf()).param("nome", "Z").param("email", "z@x.test")).andExpect(status().isForbidden());
        mvc.perform(post("/plataforma/usuarios/" + uid("plataforma@demo.test")).session(plat).with(csrf()).param("nome", "Operação da Plataforma").param("email", "plataforma@demo.test")).andExpect(flash().attribute("erro", containsString("própria conta")));
    }

    @Test void f1_indicadoresCoerentesEPaginacao() throws Exception {
        var c = recon.counts(org());
        assertTrue(c.available());
        assertNotNull(c.withSuggestion()); assertNotNull(c.divergent());
        assertTrue(c.withSuggestion() + c.divergent() <= c.bankPending());
        jdbc.sql("INSERT INTO bank_transactions(organization_id, external_ref, booked_on, amount, description, dedupe_hash) SELECT :o, 'PG-'||g, DATE '2026-11-25', (g*1.37)::numeric(18,2), 'Linha '||g, md5('pg'||g) || md5('x'||g) FROM generate_series(1,40) g").param("o", org()).update();
        var s = login("analista@demo.test");
        String p1 = mvc.perform(get("/app/" + org() + "/conciliacao").session(s)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String p2 = mvc.perform(get("/app/" + org() + "/conciliacao").session(s).param("pb", "2")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertNotEquals(p1, p2);
    }

    @Test void f2_acimaDoLimiteIndicadorFicaIndisponivelENaoZero() throws Exception {
        jdbc.sql("INSERT INTO organizations(name) VALUES ('Volume Grande Ltda')").update();
        long o = jdbc.sql("SELECT id FROM organizations WHERE name='Volume Grande Ltda'").query(Long.class).single();
        jdbc.sql("INSERT INTO memberships(user_id, organization_id, role) VALUES (:u,:o,'ORG_ADMIN')").param("u", uid("admin@demo.test")).param("o", o).update();
        jdbc.sql("INSERT INTO bank_transactions(organization_id, external_ref, booked_on, amount, description, dedupe_hash) SELECT :o, 'V-'||g, DATE '2026-11-25', 10.00, 'Volume '||g, md5('v'||g) || md5('w'||g) FROM generate_series(1,20001) g").param("o", o).update();
        var c = recon.counts(o);
        assertFalse(c.available());
        assertEquals(20001, c.bankPending());
        assertNull(c.withSuggestion()); assertNull(c.divergent());
        var s = login("admin@demo.test");
        mvc.perform(get("/app/" + o + "/painel").session(s)).andExpect(status().isOk()).andExpect(content().string(containsString("Indisponível")));
        mvc.perform(get("/app/" + o + "/conciliacao").session(s)).andExpect(status().isOk());
        mvc.perform(get("/app/" + o + "/divergencias").session(s)).andExpect(status().isOk());
    }
}
