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

/** Dados de exemplo para demonstracao. So roda com ledgerflow.demo.enabled=true e senha vinda do ambiente. */
@Component
@ConditionalOnProperty(name = "ledgerflow.demo.enabled", havingValue = "true")
public class DemoSeeder implements ApplicationRunner {
    private final JdbcClient jdbc; private final UserStore users; private final PasswordEncoder enc; private final LedgerService ledger;
    private final String password;
    private final boolean publicDemo; private final int resetHours; private final String probeEmail;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DemoSeeder.class);
    private static final String[] TABLES = { "reconciliation_matches", "bank_transactions", "statement_imports", "reconciliation_settings",
            "job_attempts", "jobs", "journal_lines", "journal_entries", "accounts", "audit_log", "password_resets", "memberships",
            "app_users", "organizations" };

    public DemoSeeder(JdbcClient jdbc, UserStore users, PasswordEncoder enc, LedgerService ledger,
                      @org.springframework.beans.factory.annotation.Value("${ledgerflow.demo.password:}") String password,
                      @org.springframework.beans.factory.annotation.Value("${ledgerflow.demo.public:false}") boolean publicDemo,
                      @org.springframework.beans.factory.annotation.Value("${ledgerflow.demo.reset-hours:3}") int resetHours,
                      @org.springframework.beans.factory.annotation.Value("${ledgerflow.demo.recovery-probe-email:}") String probeEmail) {
        this.probeEmail = probeEmail == null ? "" : probeEmail.trim();
        this.jdbc = jdbc; this.users = users; this.enc = enc; this.ledger = ledger; this.password = password;
        this.publicDemo = publicDemo; this.resetHours = Math.max(1, resetHours);
    }

    @Override public void run(ApplicationArguments args) {
        if (password.length() < 12) throw new IllegalStateException("LEDGERFLOW_DEMO_PASSWORD precisa ter ao menos 12 caracteres");
        if (publicDemo) {
            // Demonstracao publica: parte sempre de um estado limpo e se restaura sozinha (visitantes podem lancar dados).
            resetAndSeed();
            var ex = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "ledgerflow-demo-reset"); t.setDaemon(true); return t; });
            ex.scheduleWithFixedDelay(() -> { try { resetAndSeed(); } catch (RuntimeException e) { log.warn("reset da demo falhou: {}", e.toString()); } },
                    resetHours, resetHours, java.util.concurrent.TimeUnit.HOURS);
            return;
        }
        seed();
    }

    /** Apaga os dados da demonstracao publica e recria o conjunto de exemplo original, com as senhas originais. */
    public synchronized void resetAndSeed() {
        jdbc.sql("TRUNCATE TABLE " + String.join(", ", TABLES) + " RESTART IDENTITY CASCADE").update();
        seed();
        log.info("demo publica restaurada ao estado inicial");
    }

    private void seed() {
        if (users.find("admin@demo.test").isPresent()) return;
        long org = jdbc.sql("INSERT INTO organizations(name) VALUES ('Nexo Serviços Ltda (demo)') RETURNING id").query(Long.class).single();
        String h = enc.encode(password);
        long admin = users.create("admin@demo.test", "Marina Admin", h, false);
        long analyst = users.create("analista@demo.test", "Caio Analista", h, false);
        long auditor = users.create("auditor@demo.test", "Rita Auditora", h, false);
        users.create("plataforma@demo.test", "Operação da Plataforma", h, true);
        // conta isolada so para provar a entrega do e-mail de recuperacao: sem organizacao, senha aleatoria nao divulgada
        if (!probeEmail.isEmpty()) users.create(probeEmail, "Teste de recuperação", enc.encode(java.util.UUID.randomUUID() + "-" + java.util.UUID.randomUUID()), false);
        users.setMembership(admin, org, Role.ORG_ADMIN);
        users.setMembership(analyst, org, Role.ANALYST);
        users.setMembership(auditor, org, Role.AUDITOR);
        long banco = acc(org, "1.1.01", "Banco Conta Movimento", "ASSET", true);
        long caixa = acc(org, "1.1.02", "Caixa", "ASSET", false);
        long cli = acc(org, "1.1.03", "Clientes a Receber", "ASSET", false);
        long forn = acc(org, "2.1.01", "Fornecedores a Pagar", "LIABILITY", false);
        long imp = acc(org, "2.1.02", "Impostos a Recolher", "LIABILITY", false);
        long cap = acc(org, "3.1.01", "Capital Social", "EQUITY", false);
        long contratos = acc(org, "4.1.01", "Receita de Contratos de Consultoria", "REVENUE", false);
        long assin = acc(org, "4.1.02", "Receita de Assinaturas de Software", "REVENUE", false);
        long folha = acc(org, "5.1.01", "Folha de Pagamento", "EXPENSE", false);
        long alug = acc(org, "5.1.02", "Aluguel do Escritório", "EXPENSE", false);
        long soft = acc(org, "5.1.03", "Licenças de Software e Nuvem", "EXPENSE", false);
        acc(org, "5.1.04", "Tarifas Bancárias", "EXPENSE", false);
        LocalDate d = LocalDate.of(2026, 11, 3);
        post(org, "d1", d, "Aporte inicial dos sócios", "APORTE1", banco, cap, "80000.00");
        post(org, "d2", d.plusDays(2), "Contrato de consultoria, fatura 2026-045", "FAT-045", banco, contratos, "18500.00");
        post(org, "d3", d.plusDays(4), "Assinaturas de software de outubro", "ASS-10", banco, assin, "7200.00");
        post(org, "d4", d.plusDays(5), "Aluguel do escritório de novembro", "ALUG-11", alug, banco, "4200.00");
        post(org, "d5", d.plusDays(7), "Licenças de nuvem, nota 1187", "NF-1187", soft, forn, "2350.30");
        post(org, "d6", d.plusDays(9), "Contrato de consultoria, fatura 2026-046 (a receber)", "FAT-046", cli, contratos, "12400.00");
        ledger.post(org, "d7", d.plusDays(10), "Folha de novembro com retenções", "FOLHA-11", List.of(
                new Line(folha, Side.D, Money.of("9800.00")),
                new Line(imp, Side.C, Money.of("1470.00")),
                new Line(banco, Side.C, Money.of("8330.00"))));
        post(org, "d8", d.plusDays(12), "Pagamento da nota 1187", "PG-1187", forn, banco, "2350.30");
        post(org, "d9", d.plusDays(14), "Recebimento em caixa de curso presencial", "CURSO-03", caixa, assin, "900.00");
        bank(org, d, "APORTE1", "TED aporte inicial", "80000.00");
        bank(org, d.plusDays(2), "FAT-045", "Crédito fatura 2026-045", "18500.00");
        bank(org, d.plusDays(4), "ASS-10", "Crédito assinaturas", "7200.00");
        bank(org, d.plusDays(5), "ALUG-11", "PIX aluguel do escritório", "-4200.00");
        bank(org, d.plusDays(10), "FOLHA-11", "Pagamento da folha", "-8330.00");
        bank(org, d.plusDays(12), "PG-1187", "TED fornecedor nuvem", "-2350.30");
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
