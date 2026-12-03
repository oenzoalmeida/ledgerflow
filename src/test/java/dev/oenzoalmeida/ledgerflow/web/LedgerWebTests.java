package dev.oenzoalmeida.ledgerflow.web;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.oenzoalmeida.ledgerflow.ledger.LedgerService;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Line;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Side;
import dev.oenzoalmeida.ledgerflow.money.Money;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDate;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;

/** Renderiza as telas reais (controller + Thymeleaf) sobre PostgreSQL real descartavel. */
class LedgerWebTests {
    static EmbeddedPostgres pg;
    static MockMvc mvc;
    static long orgA, orgB;

    static long one(DataSource ds, String sql) throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) { rs.next(); return rs.getLong(1); }
    }

    @BeforeAll static void start() throws Exception {
        pg = EmbeddedPostgres.builder().start();
        DataSource ds = pg.getPostgresDatabase();
        Flyway.configure().dataSource(ds).locations("classpath:db/ledgerflow").load().migrate();
        orgA = one(ds, "INSERT INTO organizations(name) VALUES ('Padaria Exemplo Ltda (fictícia)') RETURNING id");
        orgB = one(ds, "INSERT INTO organizations(name) VALUES ('Outra Organização Fictícia') RETURNING id");
        long cash = one(ds, "INSERT INTO accounts(organization_id, code, name, type) VALUES (" + orgA + ",'1.1','Caixa','ASSET') RETURNING id");
        long rev = one(ds, "INSERT INTO accounts(organization_id, code, name, type) VALUES (" + orgA + ",'4.1','Receita de vendas','REVENUE') RETURNING id");
        long cashB = one(ds, "INSERT INTO accounts(organization_id, code, name, type) VALUES (" + orgB + ",'1.1','Caixa B','ASSET') RETURNING id");
        long revB = one(ds, "INSERT INTO accounts(organization_id, code, name, type) VALUES (" + orgB + ",'4.1','Receita B','REVENUE') RETURNING id");
        LedgerService ledger = new LedgerService(ds);
        for (int i = 1; i <= 45; i++) {
            String amt = i == 45 ? "1234.56" : (100 + i) + ".50";
            ledger.post(orgA, "w-" + i, LocalDate.of(2026, 3, 1).plusDays(i % 28), i == 45 ? "Venda grande" : "Venda de balcão " + i, "V" + i,
                    List.of(new Line(cash, Side.D, Money.of(amt)), new Line(rev, Side.C, Money.of(amt))));
        }
        ledger.post(orgB, "b-1", LocalDate.of(2026, 3, 2), "SEGREDO-DA-OUTRA-ORG", "B1",
                List.of(new Line(cashB, Side.D, Money.of("999.00")), new Line(revB, Side.C, Money.of("999.00"))));

        SpringResourceTemplateResolver r = new SpringResourceTemplateResolver();
        r.setApplicationContext(new StaticApplicationContext());
        r.setPrefix("classpath:/templates/"); r.setSuffix(".html"); r.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(r);
        ThymeleafViewResolver vr = new ThymeleafViewResolver();
        vr.setTemplateEngine(engine); vr.setCharacterEncoding("UTF-8");
        mvc = MockMvcBuilders.standaloneSetup(new LedgerController(new LedgerReadService(ds))).setViewResolvers(vr).build();
    }

    @AfterAll static void stop() throws Exception { pg.close(); }

    static String page(String url) throws Exception {
        String html = mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String name = url.replaceAll("[^a-z0-9]+", "_");
        Path out = Path.of("target", "lf-html"); Files.createDirectories(out);
        Files.writeString(out.resolve(name + ".html"), html);
        return html;
    }

    @Test void painelShowsBalancesInBrlAndOnlyOwnOrg() throws Exception {
        String h = page("/app/" + orgA + "/painel");
        assertTrue(h.contains("lang=\"pt-BR\""));
        assertTrue(h.contains("Padaria Exemplo Ltda"));
        assertTrue(h.contains("R$ 6.646,56") && h.contains("-R$ 6.646,56"), "saldo 5412,00 + 1234,56 em pt-BR, credor negativo");
        assertTrue(h.contains("Receita de vendas") && h.contains(">Ativo<") && h.contains(">Receita<"));
        assertFalse(h.contains("ASSET"));
        assertFalse(h.contains("SEGREDO-DA-OUTRA-ORG"));
        assertFalse(h.contains("Outra Organização"));
        assertTrue(h.contains("45</span> lançamentos"));
    }

    @Test void razaoPaginatesAndIsolatesOrganizations() throws Exception {
        String p1 = page("/app/" + orgA + "/razao");
        assertTrue(p1.contains("Página <span>1</span> de <span>3</span>"));
        assertTrue(p1.contains("Próxima"));
        assertFalse(p1.contains("Anterior"));
        String p3 = page("/app/" + orgA + "/razao?pagina=3");
        assertTrue(p3.contains("Anterior"));
        assertFalse(p3.contains("Próxima"));
        assertFalse(p3.contains("SEGREDO-DA-OUTRA-ORG"));
        String b = page("/app/" + orgB + "/razao");
        assertTrue(b.contains("SEGREDO-DA-OUTRA-ORG"));
        assertFalse(b.contains("Venda de balcão"));
    }

    @Test void unknownOrganizationIs404() throws Exception {
        mvc.perform(get("/app/999999/painel")).andExpect(status().isNotFound());
    }
}
