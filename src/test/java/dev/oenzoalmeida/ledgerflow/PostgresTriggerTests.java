package dev.oenzoalmeida.ledgerflow;

import static org.junit.jupiter.api.Assertions.*;

import dev.oenzoalmeida.ledgerflow.ledger.LedgerService;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Line;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Side;
import dev.oenzoalmeida.ledgerflow.money.Money;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.sql.*;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;

/**
 * Testes DIRETOS dos gatilhos e restricoes do PostgreSQL, com SQL puro (sem passar pelas regras da aplicacao),
 * em banco real descartavel. Cada teste usa codigos de erro proprios dos gatilhos: P0003 (conta inativa),
 * P0004 (estorno), P0006 (conciliacao), 23505 (unicidade) e 55P03 (travamento).
 */
class PostgresTriggerTests {
    static EmbeddedPostgres pg;
    static DataSource ds;
    static LedgerService ledger;
    static long org, bank, rev, extra;
    static int seq;

    @BeforeAll static void start() throws Exception {
        pg = EmbeddedPostgres.builder().start();
        ds = pg.getPostgresDatabase();
        Flyway.configure().dataSource(ds).locations("classpath:db/ledgerflow").load().migrate();
        ledger = new LedgerService(ds);
        org = one("INSERT INTO organizations(name) VALUES ('Org gatilhos') RETURNING id");
        bank = one("INSERT INTO accounts(organization_id, code, name, type, bank_account) VALUES (" + org + ",'1.1','Banco','ASSET',true) RETURNING id");
        rev = one("INSERT INTO accounts(organization_id, code, name, type) VALUES (" + org + ",'4.1','Receita','REVENUE') RETURNING id");
        extra = one("INSERT INTO accounts(organization_id, code, name, type) VALUES (" + org + ",'5.1','Despesa','EXPENSE') RETURNING id");
    }
    @AfterAll static void stop() throws Exception { pg.close(); }

    static long one(String sql) throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) { rs.next(); return rs.getLong(1); }
    }
    static String key() { return "trg-" + (++seq) + "-" + System.nanoTime(); }
    static long newAccount(String code, boolean inactive) throws SQLException {
        long id = one("INSERT INTO accounts(organization_id, code, name, type) VALUES (" + org + ",'" + code + "','Conta " + code + "','EXPENSE') RETURNING id");
        if (inactive) try (Connection c = ds.getConnection(); Statement s = c.createStatement()) { s.executeUpdate("UPDATE accounts SET active=false, inactivated_at=now() WHERE id=" + id); }
        return id;
    }
    static long entry(Connection c, String date, Long reversalOf) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("INSERT INTO journal_entries(organization_id, posted_on, description, idempotency_key, reversal_of_id) VALUES ("
                + org + ", DATE '" + date + "', 'direto', '" + key() + "', " + reversalOf + ") RETURNING id")) { rs.next(); return rs.getLong(1); }
    }
    static void line(Connection c, long entry, long acc, String side, String amt) throws SQLException {
        try (Statement s = c.createStatement()) { s.executeUpdate("INSERT INTO journal_lines(organization_id, entry_id, account_id, side, amount) VALUES (" + org + "," + entry + "," + acc + ",'" + side + "'," + amt + ")"); }
    }
    /** Lancamento valido pelo SQL puro (commit). */
    static long post(String date, long debit, long credit, String amt) throws SQLException {
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            long e = entry(c, date, null);
            line(c, e, debit, "D", amt); line(c, e, credit, "C", amt);
            c.commit();
            return e;
        }
    }
    static String stateOf(SQLException e) { return e.getSQLState(); }

    // ---- conta inativa ----
    @Test void inactiveAccountRejectsNewLinesWithP0003() throws Exception {
        long dead = newAccount("9.1", true);
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            long e = entry(c, "2026-11-10", null);
            SQLException ex = assertThrows(SQLException.class, () -> line(c, e, dead, "D", "5.00"));
            assertEquals("P0003", stateOf(ex));
            c.rollback();
        }
    }

    @Test void reversalOfOldEntryIsAllowedEvenIfAccountWasInactivatedLater() throws Exception {
        long acc = newAccount("9.2", false);
        long orig = post("2026-11-10", acc, rev, "12.00");
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) { s.executeUpdate("UPDATE accounts SET active=false, inactivated_at=now() WHERE id=" + acc); }
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            long r = entry(c, "2026-11-11", orig);
            line(c, r, acc, "C", "12.00"); line(c, r, rev, "D", "12.00");
            c.commit();
        }
        // lancamento novo normal continua barrado
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            long e = entry(c, "2026-11-12", null);
            assertEquals("P0003", stateOf(assertThrows(SQLException.class, () -> line(c, e, acc, "D", "1.00"))));
            c.rollback();
        }
    }

    // ---- estorno ----
    @Test void reversalMustMirrorTheOriginalExactly() throws Exception {
        long orig = post("2026-11-10", bank, rev, "30.00");
        try (Connection c = ds.getConnection()) { // valor diferente, mas equilibrado
            c.setAutoCommit(false);
            long r = entry(c, "2026-11-11", orig);
            line(c, r, bank, "C", "29.00"); line(c, r, rev, "D", "29.00");
            assertEquals("P0004", stateOf(assertThrows(SQLException.class, c::commit)));
        }
        try (Connection c = ds.getConnection()) { // conta diferente
            c.setAutoCommit(false);
            long r = entry(c, "2026-11-11", orig);
            line(c, r, bank, "C", "30.00"); line(c, r, extra, "D", "30.00");
            assertEquals("P0004", stateOf(assertThrows(SQLException.class, c::commit)));
        }
        try (Connection c = ds.getConnection()) { // lado igual ao original (nao e espelho)
            c.setAutoCommit(false);
            long r = entry(c, "2026-11-11", orig);
            line(c, r, bank, "D", "30.00"); line(c, r, rev, "C", "30.00");
            assertEquals("P0004", stateOf(assertThrows(SQLException.class, c::commit)));
        }
        try (Connection c = ds.getConnection()) { // espelho exato passa
            c.setAutoCommit(false);
            long r = entry(c, "2026-11-11", orig);
            line(c, r, bank, "C", "30.00"); line(c, r, rev, "D", "30.00");
            c.commit();
        }
    }

    @Test void reversalCannotPrecedeOriginalNorReverseAReversal() throws Exception {
        long orig = post("2026-11-10", bank, rev, "8.00");
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            SQLException ex = assertThrows(SQLException.class, () -> entry(c, "2026-11-09", orig));
            assertEquals("P0004", stateOf(ex));
            c.rollback();
        }
        long rev1;
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            rev1 = entry(c, "2026-11-10", orig);
            line(c, rev1, bank, "C", "8.00"); line(c, rev1, rev, "D", "8.00");
            c.commit();
        }
        long reversalId = rev1;
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            assertEquals("P0004", stateOf(assertThrows(SQLException.class, () -> entry(c, "2026-11-12", reversalId))));
            c.rollback();
        }
    }

    @Test void concurrentReversalsOfTheSameEntryYieldExactlyOne() throws Exception {
        long orig = post("2026-11-10", bank, rev, "21.00");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger(), dup = new AtomicInteger();
        List<Future<?>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) fs.add(pool.submit(() -> {
            go.await();
            try (Connection c = ds.getConnection()) {
                c.setAutoCommit(false);
                long r = entry(c, "2026-11-11", orig);
                line(c, r, bank, "C", "21.00"); line(c, r, rev, "D", "21.00");
                c.commit();
                ok.incrementAndGet();
            } catch (SQLException e) { if ("23505".equals(e.getSQLState())) dup.incrementAndGet(); else throw e; }
            return null;
        }));
        go.countDown();
        for (var f : fs) f.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1, ok.get());
        assertEquals(3, dup.get());
        assertEquals(1, one("SELECT count(*) FROM journal_entries WHERE reversal_of_id=" + orig));
    }

    // ---- conciliacao ----
    private long bankTx(String amt) throws SQLException {
        return one("INSERT INTO bank_transactions(organization_id, booked_on, amount, description, dedupe_hash) VALUES (" + org + ", DATE '2026-11-10', " + amt + ", 'extrato', '" + key() + key() + "') RETURNING id");
    }
    private void match(long b, long e) throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.executeUpdate("INSERT INTO reconciliation_matches(organization_id, bank_transaction_id, journal_entry_id, status, score) VALUES (" + org + "," + b + "," + e + ",'MANUAL',1.000)");
        }
    }

    @Test void matchWithDifferentAmountIsRejectedWithP0006() throws Exception {
        long e = post("2026-11-10", bank, rev, "11.00");
        long b = bankTx("10.00");
        assertEquals("P0006", stateOf(assertThrows(SQLException.class, () -> match(b, e))));
        long semBanco = post("2026-11-10", extra, rev, "10.00"); // nao toca conta bancaria: efeito liquido zero
        assertEquals("P0006", stateOf(assertThrows(SQLException.class, () -> match(b, semBanco))));
        long ok = post("2026-11-10", bank, rev, "10.00");
        match(b, ok);
        assertEquals(1, one("SELECT count(*) FROM reconciliation_matches WHERE bank_transaction_id=" + b));
    }

    @Test void matchSignMustAlsoAgree() throws Exception {
        long saida = post("2026-11-10", extra, bank, "6.00"); // credito no banco: efeito -6,00
        long bEntrada = bankTx("6.00");
        assertEquals("P0006", stateOf(assertThrows(SQLException.class, () -> match(bEntrada, saida))));
        long bSaida = bankTx("-6.00");
        match(bSaida, saida);
    }

    @Test void concurrentMatchesOfSameBankTransactionYieldOne() throws Exception {
        long b = bankTx("14.00");
        long e1 = post("2026-11-10", bank, rev, "14.00"), e2 = post("2026-11-10", bank, rev, "14.00");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger(), dup = new AtomicInteger();
        List<Future<?>> fs = new java.util.ArrayList<>();
        for (long e : new long[] { e1, e2 }) fs.add(pool.submit(() -> {
            go.await();
            try { match(b, e); ok.incrementAndGet(); } catch (SQLException x) { if ("23505".equals(x.getSQLState())) dup.incrementAndGet(); else throw x; }
            return null;
        }));
        go.countDown();
        for (var f : fs) f.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1, ok.get());
        assertEquals(1, dup.get());
    }

    // ---- corrida entre lancar e inativar ----
    @Test void postingHoldsTheAccountSoInactivationWaitsAndSeesTheBalance() throws Exception {
        long acc = newAccount("9.3", false);
        try (Connection poster = ds.getConnection(); Connection admin = ds.getConnection()) {
            poster.setAutoCommit(false);
            long e = entry(poster, "2026-11-10", null);
            line(poster, e, acc, "D", "50.00"); line(poster, e, rev, "C", "50.00"); // ainda sem commit; o gatilho travou a conta
            admin.setAutoCommit(false);
            try (Statement s = admin.createStatement()) { s.execute("SET lock_timeout = '400ms'"); }
            SQLException ex = assertThrows(SQLException.class, () -> {
                try (Statement s = admin.createStatement()) { s.executeQuery("SELECT id FROM accounts WHERE id=" + acc + " FOR UPDATE"); }
            });
            assertEquals("55P03", stateOf(ex), "inativar espera o lancamento em curso");
            admin.rollback();
            poster.commit();
            // agora a inativacao enxerga o saldo
            try (Statement s = admin.createStatement(); ResultSet rs = s.executeQuery("SELECT SUM(CASE side WHEN 'D' THEN amount ELSE -amount END) FROM journal_lines WHERE account_id=" + acc)) {
                rs.next();
                assertEquals(0, rs.getBigDecimal(1).compareTo(new java.math.BigDecimal("50.00")));
            }
        }
    }

    @Test void inactivationFirstBlocksTheConcurrentPostingAfterCommit() throws Exception {
        long acc = newAccount("9.4", false);
        try (Connection admin = ds.getConnection(); Connection poster = ds.getConnection()) {
            admin.setAutoCommit(false);
            try (Statement s = admin.createStatement()) { s.executeQuery("SELECT id FROM accounts WHERE id=" + acc + " FOR UPDATE"); s.executeUpdate("UPDATE accounts SET active=false, inactivated_at=now() WHERE id=" + acc); }
            poster.setAutoCommit(false);
            long e = entry(poster, "2026-11-10", null);
            ExecutorService pool = Executors.newSingleThreadExecutor();
            Future<SQLException> f = pool.submit(() -> {
                try { line(poster, e, acc, "D", "9.00"); return null; } catch (SQLException x) { return x; }
            });
            Thread.sleep(300);
            assertFalse(f.isDone(), "o lancamento espera a inativacao terminar");
            admin.commit();
            SQLException x = f.get(10, TimeUnit.SECONDS);
            pool.shutdown();
            assertNotNull(x);
            assertEquals("P0003", stateOf(x));
            poster.rollback();
        }
    }

    @Test void applicationServiceStillWorksAfterTriggers() {
        var p = ledger.post(org, key(), LocalDate.of(2026, 11, 15), "Pelo servico", null, List.of(new Line(bank, Side.D, Money.of("1.00")), new Line(rev, Side.C, Money.of("1.00"))));
        assertFalse(p.replayed());
    }
}
