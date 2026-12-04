package dev.oenzoalmeida.ledgerflow;

import static org.junit.jupiter.api.Assertions.*;

import dev.oenzoalmeida.ledgerflow.ledger.LedgerException;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Line;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService.Side;
import dev.oenzoalmeida.ledgerflow.money.Money;
import dev.oenzoalmeida.ledgerflow.reconciliation.MatchStore;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.sql.*;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;

/** Testes de integracao em PostgreSQL real e descartavel (embutido no processo de teste, sem rede nem producao). */
class LedgerPostgresTests {
    static EmbeddedPostgres pg;
    static DataSource ds;
    static LedgerService ledger;
    static MatchStore matches;
    static long orgA, orgB, cashA, revA, cashB;

    @BeforeAll static void start() throws Exception {
        pg = EmbeddedPostgres.builder().start();
        ds = pg.getPostgresDatabase();
        Flyway.configure().dataSource(ds).locations("classpath:db/ledgerflow").load().migrate();
        ledger = new LedgerService(ds);
        matches = new MatchStore(ds);
        orgA = insert("INSERT INTO organizations(name) VALUES ('Org A ficticia') RETURNING id");
        orgB = insert("INSERT INTO organizations(name) VALUES ('Org B ficticia') RETURNING id");
        cashA = insert("INSERT INTO accounts(organization_id, code, name, type, bank_account) VALUES (" + orgA + ",'1.1','Caixa','ASSET',true) RETURNING id");
        revA = insert("INSERT INTO accounts(organization_id, code, name, type) VALUES (" + orgA + ",'4.1','Receita','REVENUE') RETURNING id");
        cashB = insert("INSERT INTO accounts(organization_id, code, name, type) VALUES (" + orgB + ",'1.1','Caixa','ASSET') RETURNING id");
    }

    @AfterAll static void stop() throws Exception { pg.close(); }

    static long insert(String sql) throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) { rs.next(); return rs.getLong(1); }
    }
    static List<Line> sale(String amt) {
        return List.of(new Line(cashA, Side.D, Money.of(amt)), new Line(revA, Side.C, Money.of(amt)));
    }
    static long count(String sql) throws SQLException { return insert(sql); }

    @Test void postsBalancedEntryAndComputesBalance() {
        var p = ledger.post(orgA, "k-balance", LocalDate.of(2026, 3, 1), "Venda", "V1", sale("150.00"));
        assertFalse(p.replayed());
        assertEquals(2, ledger.lines(orgA, p.entryId()).size());
        assertEquals(Money.of("150.00"), ledger.balance(orgA, cashA));
        assertEquals(Money.of("-150.00"), ledger.balance(orgA, revA));
    }

    @Test void applicationRejectsUnbalancedAndInvalidEntries() {
        var bad = List.of(new Line(cashA, Side.D, Money.of("10.00")), new Line(revA, Side.C, Money.of("9.99")));
        assertEquals(LedgerException.Kind.UNBALANCED,
                assertThrows(LedgerException.class, () -> ledger.post(orgA, "k-bad", LocalDate.now(), "x", null, bad)).kind());
        assertThrows(LedgerException.class, () -> ledger.post(orgA, "k-one", LocalDate.now(), "x", null, List.of(new Line(cashA, Side.D, Money.of("1.00")))));
        assertThrows(LedgerException.class, () -> ledger.post(orgA, "k-zero", LocalDate.now(), "x", null,
                List.of(new Line(cashA, Side.D, Money.ZERO), new Line(revA, Side.C, Money.ZERO))));
    }

    @Test void databaseItselfRejectsUnbalancedEntryAtCommit() throws Exception {
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            long entry;
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                    "INSERT INTO journal_entries(organization_id, posted_on, description, idempotency_key) VALUES (" + orgA + ", now(), 'direto', 'k-db-unbalanced') RETURNING id")) { rs.next(); entry = rs.getLong(1); }
            try (Statement s = c.createStatement()) {
                s.executeUpdate("INSERT INTO journal_lines(organization_id, entry_id, account_id, side, amount) VALUES (" + orgA + "," + entry + "," + cashA + ",'D',10.00)");
                s.executeUpdate("INSERT INTO journal_lines(organization_id, entry_id, account_id, side, amount) VALUES (" + orgA + "," + entry + "," + revA + ",'C',9.00)");
            }
            SQLException e = assertThrows(SQLException.class, c::commit);
            assertEquals("P0002", e.getSQLState());
            c.rollback();
        }
        assertEquals(0, count("SELECT count(*) FROM journal_entries WHERE idempotency_key='k-db-unbalanced'"));
    }

    @Test void entryWithoutLinesIsRejectedAtCommit() throws Exception {
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.executeUpdate("INSERT INTO journal_entries(organization_id, posted_on, description, idempotency_key) VALUES (" + orgA + ", now(), 'vazio', 'k-empty')");
            }
            assertEquals("P0002", assertThrows(SQLException.class, c::commit).getSQLState());
            c.rollback();
        }
    }

    @Test void postedEntriesAndAuditAreImmutable() throws Exception {
        var p = ledger.post(orgA, "k-immutable", LocalDate.now(), "Imutavel", null, sale("5.00"));
        insert("INSERT INTO audit_log(organization_id, actor, action, entity) VALUES (" + orgA + ",'t','X','e') RETURNING id");
        for (String sql : new String[]{
                "UPDATE journal_lines SET amount = 1 WHERE entry_id = " + p.entryId(),
                "DELETE FROM journal_lines WHERE entry_id = " + p.entryId(),
                "UPDATE journal_entries SET description = 'x' WHERE id = " + p.entryId(),
                "DELETE FROM journal_entries WHERE id = " + p.entryId(),
                "UPDATE audit_log SET action = 'Y'", "DELETE FROM audit_log"}) {
            try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
                SQLException e = assertThrows(SQLException.class, () -> s.executeUpdate(sql), sql);
                assertEquals("P0001", e.getSQLState(), sql);
            }
        }
    }

    @Test void idempotencyKeyPreventsDuplicatePostingAndSurvivesRace() throws Exception {
        long before = count("SELECT count(*) FROM journal_entries WHERE organization_id=" + orgA);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<LedgerService.Posted>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) fs.add(pool.submit(() -> ledger.post(orgA, "k-race", LocalDate.now(), "Corrida", null, sale("7.00"))));
        java.util.Set<Long> ids = new java.util.HashSet<>();
        int created = 0;
        for (var f : fs) { var p = f.get(); ids.add(p.entryId()); if (!p.replayed()) created++; }
        pool.shutdown();
        assertEquals(1, ids.size());
        assertEquals(1, created);
        assertEquals(before + 1, count("SELECT count(*) FROM journal_entries WHERE organization_id=" + orgA));
    }

    @Test void reversalIsTraceableInvertsLinesAndHappensOnlyOnce() {
        var p = ledger.post(orgA, "k-rev-orig", LocalDate.now(), "Para estornar", null, sale("40.00"));
        Money before = ledger.balance(orgA, cashA);
        var r = ledger.reverse(orgA, p.entryId(), "k-rev-1", LocalDate.now(), "erro de digitacao");
        assertEquals(before.minus(Money.of("40.00")), ledger.balance(orgA, cashA));
        assertEquals(Side.C, ledger.lines(orgA, r.entryId()).get(0).side());
        assertEquals(LedgerException.Kind.ALREADY_REVERSED,
                assertThrows(LedgerException.class, () -> ledger.reverse(orgA, p.entryId(), "k-rev-2", LocalDate.now(), "de novo")).kind());
        assertTrue(ledger.reverse(orgA, p.entryId(), "k-rev-1", LocalDate.now(), "replay").replayed());
    }

    @Test void organizationsAreIsolated() {
        var p = ledger.post(orgA, "k-iso", LocalDate.now(), "Da org A", null, sale("3.00"));
        // org B nao enxerga nem estorna lancamento da org A
        assertTrue(ledger.lines(orgB, p.entryId()).isEmpty());
        assertEquals(LedgerException.Kind.NOT_FOUND,
                assertThrows(LedgerException.class, () -> ledger.reverse(orgB, p.entryId(), "k-iso-rev", LocalDate.now(), "x")).kind());
        // org B nao pode lancar contra conta da org A (FK composta)
        var cross = List.of(new Line(cashA, Side.D, Money.of("1.00")), new Line(cashB, Side.C, Money.of("1.00")));
        assertEquals(LedgerException.Kind.NOT_FOUND,
                assertThrows(LedgerException.class, () -> ledger.post(orgB, "k-cross", LocalDate.now(), "cruzado", null, cross)).kind());
        assertEquals(Money.ZERO, ledger.balance(orgB, cashA));
    }

    @Test void concurrentReconciliationConfirmsExactlyOnce() throws Exception {
        long bank = insert("INSERT INTO bank_transactions(organization_id, booked_on, amount, description, dedupe_hash) VALUES (" + orgA + ", now(), 88.00, 'extrato', 'h-conc-1') RETURNING id");
        long e1 = ledger.post(orgA, "k-c1", LocalDate.now(), "c1", null, sale("88.00")).entryId();
        long e2 = ledger.post(orgA, "k-c2", LocalDate.now(), "c2", null, sale("88.00")).entryId();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        List<Future<?>> fs = List.of(
                pool.submit(() -> { go.await(); if (matches.confirm(orgA, bank, e1, "MANUAL", 0.8)) ok.incrementAndGet(); return null; }),
                pool.submit(() -> { go.await(); if (matches.confirm(orgA, bank, e2, "MANUAL", 0.8)) ok.incrementAndGet(); return null; }));
        go.countDown();
        for (var f : fs) f.get();
        pool.shutdown();
        assertEquals(1, ok.get());
        assertEquals(1, count("SELECT count(*) FROM reconciliation_matches WHERE bank_transaction_id=" + bank));
        // O mesmo lancamento tambem nao pode servir a duas transacoes bancarias.
        long bank2 = insert("INSERT INTO bank_transactions(organization_id, booked_on, amount, description, dedupe_hash) VALUES (" + orgA + ", now(), 88.00, 'extrato2', 'h-conc-2') RETURNING id");
        long winner = insert("SELECT journal_entry_id FROM reconciliation_matches WHERE bank_transaction_id=" + bank);
        assertFalse(matches.confirm(orgA, bank2, winner, "AUTO", 0.95));
    }

    @Test void matchCannotCrossOrganizations() throws Exception {
        long bankB = insert("INSERT INTO bank_transactions(organization_id, booked_on, amount, description, dedupe_hash) VALUES (" + orgB + ", now(), 9.00, 'b', 'h-cross') RETURNING id");
        long entryA = ledger.post(orgA, "k-mx", LocalDate.now(), "mx", null, sale("9.00")).entryId();
        assertEquals(LedgerException.Kind.NOT_FOUND,
                assertThrows(LedgerException.class, () -> matches.confirm(orgB, bankB, entryA, "MANUAL", 0.5)).kind());
    }

    @Test void importDeduplicationIsEnforcedByConstraint() throws Exception {
        insert("INSERT INTO bank_transactions(organization_id, booked_on, amount, description, dedupe_hash) VALUES (" + orgA + ", now(), 1.00, 'd', 'h-dup') RETURNING id");
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            SQLException e = assertThrows(SQLException.class, () -> s.executeQuery(
                    "INSERT INTO bank_transactions(organization_id, booked_on, amount, description, dedupe_hash) VALUES (" + orgA + ", now(), 1.00, 'd', 'h-dup') RETURNING id"));
            assertEquals("23505", e.getSQLState());
        }
    }
}
