package dev.oenzoalmeida.ledgerflow;

import dev.oenzoalmeida.ledgerflow.money.Money;
import dev.oenzoalmeida.ledgerflow.reconciliation.Reconciler;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * Benchmark com dados sinteticos em PostgreSQL descartavel (embutido). Nao roda na suite padrao
 * (nome sem sufixo Test/Tests). Executar: mvn -Dtest=LedgerBenchmark -Dlf.bench.n=10000 test
 */
class LedgerBenchmark {
    @Test void run() throws Exception {
        int n = Integer.getInteger("lf.bench.n", 1000);
        try (EmbeddedPostgres pg = EmbeddedPostgres.builder().start()) {
            var ds = pg.getPostgresDatabase();
            Flyway.configure().dataSource(ds).locations("classpath:db/ledgerflow").load().migrate();
            long org, cash, rev;
            try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
                org = one(s, "INSERT INTO organizations(name) VALUES ('Bench') RETURNING id");
                cash = one(s, "INSERT INTO accounts(organization_id, code, name, type) VALUES (" + org + ",'1.1','Caixa','ASSET') RETURNING id");
                rev = one(s, "INSERT INTO accounts(organization_id, code, name, type) VALUES (" + org + ",'4.1','Receita','REVENUE') RETURNING id");
            }
            Random r = new Random(42);
            long t0 = System.nanoTime();
            if (Boolean.getBoolean("lf.bench.bulk")) {
                // Carga em massa por SQL (mesmos triggers de balanco), para o volume de 100k.
                try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
                    c.setAutoCommit(false);
                    s.execute("INSERT INTO journal_entries(organization_id, posted_on, description, external_ref, idempotency_key) SELECT " + org + ", DATE '2026-01-01' + (g % 330), 'Venda sintetica ' || g, 'R' || g, 'bench-' || g FROM generate_series(0," + (n - 1) + ") g");
                    s.execute("INSERT INTO journal_lines(organization_id, entry_id, account_id, side, amount) SELECT " + org + ", e.id, " + cash + ", 'D', (10 + (e.id * 7919 % 99000))::numeric + 0.5 FROM journal_entries e WHERE e.organization_id=" + org);
                    s.execute("INSERT INTO journal_lines(organization_id, entry_id, account_id, side, amount) SELECT " + org + ", e.id, " + rev + ", 'C', (10 + (e.id * 7919 % 99000))::numeric + 0.5 FROM journal_entries e WHERE e.organization_id=" + org);
                    c.commit();
                }
            } else try (Connection c = ds.getConnection()) {
                c.setAutoCommit(false);
                int batch = 0;
                for (int i = 0; i < n; i++) {
                    long id;
                    try (PreparedStatement ps = c.prepareStatement("INSERT INTO journal_entries(organization_id, posted_on, description, external_ref, idempotency_key) VALUES (?,?,?,?,?) RETURNING id")) {
                        ps.setLong(1, org); ps.setDate(2, java.sql.Date.valueOf(LocalDate.of(2026, 1, 1).plusDays(i % 330)));
                        ps.setString(3, "Venda sintetica " + i); ps.setString(4, "R" + i); ps.setString(5, "bench-" + i);
                        try (ResultSet rs = ps.executeQuery()) { rs.next(); id = rs.getLong(1); }
                    }
                    String amt = String.valueOf(10 + r.nextInt(99000)) + "." + String.format("%02d", r.nextInt(100));
                    try (PreparedStatement ps = c.prepareStatement("INSERT INTO journal_lines(organization_id, entry_id, account_id, side, amount) VALUES (?,?,?,?,?::numeric)")) {
                        ps.setLong(1, org); ps.setLong(2, id); ps.setLong(3, cash); ps.setString(4, "D"); ps.setString(5, amt); ps.addBatch();
                        ps.setLong(1, org); ps.setLong(2, id); ps.setLong(3, rev); ps.setString(4, "C"); ps.setString(5, amt); ps.addBatch();
                        ps.executeBatch();
                    }
                    if (++batch == 500) { c.commit(); batch = 0; }
                }
                c.commit();
            }
            double insMs = (System.nanoTime() - t0) / 1e6;
            try (Connection c = ds.getConnection(); Statement s = c.createStatement()) { s.execute("ANALYZE"); }
            System.out.printf("BENCH n=%d insert(%d lancamentos, %d linhas, com triggers de balanco)=%.0f ms%n", n, n, 2 * n, insMs);
            q(ds, "saldo da conta (agregado)", "SELECT sum(CASE side WHEN 'D' THEN amount ELSE -amount END) FROM journal_lines WHERE organization_id=" + org + " AND account_id=" + cash);
            q(ds, "pagina do razao (50 mais recentes por data)", "SELECT id, posted_on, description FROM journal_entries WHERE organization_id=" + org + " ORDER BY posted_on DESC, id DESC LIMIT 50");
            q(ds, "filtro por periodo (1 mes) contagem", "SELECT count(*) FROM journal_entries WHERE organization_id=" + org + " AND posted_on BETWEEN '2026-03-01' AND '2026-03-31'");
            List<Reconciler.Item> bank = new ArrayList<>(), ent = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Money m = Money.of(String.valueOf(10 + r.nextInt(99000)) + "." + String.format("%02d", r.nextInt(100)));
                LocalDate d = LocalDate.of(2026, 1, 1).plusDays(i % 330);
                ent.add(new Reconciler.Item(i, m, d, "R" + i, "Venda sintetica " + i));
                bank.add(new Reconciler.Item(i, m, d.plusDays(r.nextInt(2)), i % 3 == 0 ? "R" + i : null, "PIX sintetico " + i));
            }
            long t1 = System.nanoTime();
            var res = Reconciler.run(bank, ent, Reconciler.Config.defaults());
            System.out.printf("BENCH n=%d conciliacao em memoria: %.0f ms | auto=%d ambiguos=%d sem par=%d%n", n, (System.nanoTime() - t1) / 1e6, res.auto().size(), res.ambiguous().size(), res.unmatched().size());
        }
    }
    static long one(Statement s, String sql) throws SQLException { try (ResultSet rs = s.executeQuery(sql)) { rs.next(); return rs.getLong(1); } }
    static void q(javax.sql.DataSource ds, String label, String sql) throws SQLException {
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            String plan = "";
            try (ResultSet rs = s.executeQuery("EXPLAIN (ANALYZE, FORMAT TEXT) " + sql)) { while (rs.next()) { String l = rs.getString(1); if (l.startsWith("Execution Time") || l.contains("Scan") || l.contains("Index")) plan += " | " + l.trim(); } }
            System.out.println("BENCH " + label + plan);
        }
    }
}
