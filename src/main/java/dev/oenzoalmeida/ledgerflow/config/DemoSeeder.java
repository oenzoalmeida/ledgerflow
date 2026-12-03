package dev.oenzoalmeida.ledgerflow.config;

import dev.oenzoalmeida.ledgerflow.auth.Role;
import dev.oenzoalmeida.ledgerflow.auth.UserStore;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Line;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Side;
import dev.oenzoalmeida.ledgerflow.money.Money;
import java.time.LocalDate;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Dados 100% ficticios para demonstracao local. So roda com ledgerflow.demo.enabled=true e senha vinda do ambiente. */
@Component
@ConditionalOnProperty(name = "ledgerflow.demo.enabled", havingValue = "true")
public class DemoSeeder implements ApplicationRunner {
    private final JdbcClient jdbc; private final UserStore users; private final PasswordEncoder enc; private final LedgerService ledger;
    private final String password;

    public DemoSeeder(JdbcClient jdbc, UserStore users, PasswordEncoder enc, LedgerService ledger,
                      @org.springframework.beans.factory.annotation.Value("${ledgerflow.demo.password:}") String password) {
        this.jdbc = jdbc; this.users = users; this.enc = enc; this.ledger = ledger; this.password = password;
    }

    @Override public void run(ApplicationArguments args) {
        if (password.length() < 12) throw new IllegalStateException("LEDGERFLOW_DEMO_PASSWORD precisa ter ao menos 12 caracteres");
        if (users.find("admin@demo.test").isPresent()) return;
        long org = jdbc.sql("INSERT INTO organizations(name) VALUES ('Padaria Exemplo Ltda (demo)') RETURNING id").query(Long.class).single();
        String h = enc.encode(password);
        long admin = users.create("admin@demo.test", "Marina Admin", h, false);
        long analyst = users.create("analista@demo.test", "Caio Analista", h, false);
        long auditor = users.create("auditor@demo.test", "Rita Auditora", h, false);
        users.create("plataforma@demo.test", "Operação da Plataforma", h, true);
        users.setMembership(admin, org, Role.ORG_ADMIN);
        users.setMembership(analyst, org, Role.ANALYST);
        users.setMembership(auditor, org, Role.AUDITOR);
        long banco = acc(org, "1.1.01", "Banco Conta Movimento", "ASSET", true);
        long caixa = acc(org, "1.1.02", "Caixa", "ASSET", false);
        long cap = acc(org, "3.1.01", "Capital Social", "EQUITY", false);
        long rec = acc(org, "4.1.01", "Receita de Vendas", "REVENUE", false);
        long alug = acc(org, "5.1.01", "Aluguel", "EXPENSE", false);
        long forn = acc(org, "5.1.02", "Fornecedores", "EXPENSE", false);
        LocalDate d = LocalDate.of(2026, 11, 3);
        post(org, "d1", d, "Aporte inicial", "APORTE1", banco, cap, "50000.00");
        post(org, "d2", d.plusDays(2), "Vendas da semana", "VENDA-45", banco, rec, "8420.50");
        post(org, "d3", d.plusDays(5), "Aluguel de novembro", "ALUG-11", alug, banco, "3200.00");
        post(org, "d4", d.plusDays(7), "Compra de farinha", "NF-1187", forn, banco, "1875.30");
        post(org, "d5", d.plusDays(9), "Venda balcão", "VENDA-46", caixa, rec, "640.00");
        bank(org, d, "APORTE1", "TED Aporte inicial", "50000.00");
        bank(org, d.plusDays(2), "VENDA-45", "Crédito vendas cartão", "8420.50");
        bank(org, d.plusDays(5), "ALUG-11", "PIX aluguel", "-3200.00");
        bank(org, d.plusDays(8), "TARIFA-11", "Tarifa bancária", "-49.90");
    }

    private long acc(long org, String code, String name, String type, boolean bank) {
        return jdbc.sql("INSERT INTO accounts(organization_id, code, name, type, bank_account) VALUES (:o,:c,:n,:t,:b) RETURNING id")
                .param("o", org).param("c", code).param("n", name).param("t", type).param("b", bank).query(Long.class).single();
    }
    private void post(long org, String key, LocalDate date, String desc, String ref, long debit, long credit, String v) {
        ledger.post(org, key, date, desc, ref, List.of(new Line(debit, Side.D, Money.of(v)), new Line(credit, Side.C, Money.of(v))));
    }
    private void bank(long org, LocalDate date, String ref, String desc, String v) {
        jdbc.sql("INSERT INTO bank_transactions(organization_id, external_ref, booked_on, amount, description, dedupe_hash) VALUES (:o,:r,:d,:a::numeric,:x,:h)")
                .param("o", org).param("r", ref).param("d", date).param("a", v).param("x", desc)
                .param("h", sha(org + "|" + ref + "|" + date + "|" + v))
                .update();
    }
    private static String sha(String t) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(t.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
