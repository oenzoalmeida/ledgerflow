package dev.oenzoalmeida.ledgerflow.jobs;

import static org.junit.jupiter.api.Assertions.*;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** Reserva, fencing, retentativa, idempotencia por conteudo, atomicidade efeito+confirmacao e sanitizacao. PostgreSQL real. */
@SpringBootTest
class JobQueueHardeningTests {
    static EmbeddedPostgres pg;
    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        pg = EmbeddedPostgres.builder().start();
        r.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("ledgerflow.jobs.worker", () -> "false");
    }
    @AfterAll static void stop() throws Exception { pg.close(); }

    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate tx;
    long org;

    @BeforeEach void setup() {
        jdbc.sql("CREATE TABLE IF NOT EXISTS test_effects(job_key text NOT NULL, who text NOT NULL)").update();
        jdbc.sql("TRUNCATE test_effects").update();
        jdbc.sql("TRUNCATE job_attempts, jobs").update();
        org = jdbc.sql("INSERT INTO organizations(name) VALUES (:n) RETURNING id").param("n", "Fila2 " + System.nanoTime()).query(Long.class).single();
    }

    JobService worker(double lease) { return new JobService(jdbc, tx, lease); }
    void effect(String key, String who) { jdbc.sql("INSERT INTO test_effects(job_key, who) VALUES (:k,:w)").param("k", key).param("w", who).update(); }
    long effects(String key) { return jdbc.sql("SELECT count(*) FROM test_effects WHERE job_key=:k").param("k", key).query(Long.class).single(); }
    String status(long id) { return jdbc.sql("SELECT status FROM jobs WHERE id=:i").param("i", id).query(String.class).single(); }
    int attempts(long id) { return jdbc.sql("SELECT attempts FROM jobs WHERE id=:i").param("i", id).query(Integer.class).single(); }

    @Test void reservaExpiradaDuranteExecucaoNaoDuplicaEfeito() throws Exception {
        var a = worker(120); var b = worker(120);
        var q = a.enqueue(org, JobService.Kind.RECONCILE_AUTO, "exp", "u@x", "{}", null, 3);
        b.register(JobService.Kind.RECONCILE_AUTO, j -> { effect("exp", "B"); return "B ok"; });
        ExecutorService other = Executors.newSingleThreadExecutor();
        a.register(JobService.Kind.RECONCILE_AUTO, j -> {
            effect("exp", "A");
            // enquanto A ainda executa, a reserva vence e o worker B recupera e conclui o job
            return other.submit(() -> { jdbc.sql("UPDATE jobs SET locked_until = now() - interval '1 second' WHERE id=:i").param("i", j.id()).update(); assertEquals(1, b.recoverExpired()); assertTrue(b.runOne()); return "ok"; }).get(20, TimeUnit.SECONDS);
        });
        assertTrue(a.runOne());
        other.shutdown();
        assertEquals("SUCCEEDED", status(q.id()));
        assertEquals(1, effects("exp"), "o efeito do worker antigo deve ser revertido");
        assertEquals("B", jdbc.sql("SELECT who FROM test_effects WHERE job_key='exp'").query(String.class).single());
        assertEquals(2, attempts(q.id()));
        assertEquals("ABANDONED", jdbc.sql("SELECT outcome FROM job_attempts WHERE job_id=:i AND attempt=1").param("i", q.id()).query(String.class).single());
        assertEquals("SUCCEEDED", jdbc.sql("SELECT outcome FROM job_attempts WHERE job_id=:i AND attempt=2").param("i", q.id()).query(String.class).single());
    }

    @Test void heartbeatMantemAReservaEmJobLento() throws Exception {
        var a = worker(1.0); var b = worker(1.0);
        var q = a.enqueue(org, JobService.Kind.RECONCILE_AUTO, "slow", "u@x", "{}", null, 3);
        a.register(JobService.Kind.RECONCILE_AUTO, j -> { Thread.sleep(2600); effect("slow", "A"); return "ok"; });
        ExecutorService ex = Executors.newSingleThreadExecutor();
        var run = ex.submit(() -> a.runOne());
        int recovered = 0;
        long end = System.currentTimeMillis() + 2300;
        while (System.currentTimeMillis() < end) { recovered += b.recoverExpired(); Thread.sleep(150); }
        assertTrue(run.get(10, TimeUnit.SECONDS));
        ex.shutdown();
        assertEquals(0, recovered, "reserva renovada nao pode ser recuperada");
        assertEquals("SUCCEEDED", status(q.id()));
        assertEquals(1, attempts(q.id()));
        assertEquals(1, effects("slow"));
    }

    @Test void workerQueMorreuERecuperadoSemDuplicar() {
        var a = worker(120); var b = worker(120);
        var q = a.enqueue(org, JobService.Kind.RECONCILE_AUTO, "dead", "u@x", "{}", null, 3);
        assertTrue(a.claim().isPresent());
        jdbc.sql("UPDATE jobs SET locked_until = now() - interval '1 second' WHERE id=:i").param("i", q.id()).update();
        b.register(JobService.Kind.RECONCILE_AUTO, j -> { effect("dead", "B"); return "ok"; });
        assertEquals(1, b.drain(10) > 0 ? 1 : 0);
        assertEquals("SUCCEEDED", status(q.id()));
        assertEquals(1, effects("dead"));
        assertEquals(2, jdbc.sql("SELECT count(*) FROM job_attempts WHERE job_id=:i").param("i", q.id()).query(Long.class).single());
    }

    @Test void falhaEntreEfeitoEConfirmacaoReverteTudoEDepoisAplicaUmaVez() {
        var a = worker(120);
        var q = a.enqueue(org, JobService.Kind.RECONCILE_AUTO, "atom", "u@x", "{}", null, 3);
        a.register(JobService.Kind.RECONCILE_AUTO, j -> { effect("atom", "A"); return "ok"; });
        a.beforeCompleteHook = () -> { throw new IllegalStateException("queda simulada antes de confirmar"); };
        assertTrue(a.runOne());
        assertEquals(0, effects("atom"), "sem confirmacao, o efeito nao pode permanecer");
        assertEquals("QUEUED", status(q.id()));
        a.beforeCompleteHook = null;
        jdbc.sql("UPDATE jobs SET run_after=now() WHERE id=:i").param("i", q.id()).update();
        assertTrue(a.runOne());
        assertEquals("SUCCEEDED", status(q.id()));
        assertEquals(1, effects("atom"));
        assertEquals("FAILED", jdbc.sql("SELECT outcome FROM job_attempts WHERE job_id=:i AND attempt=1").param("i", q.id()).query(String.class).single());
    }

    @Test void workersConcorrentesComEfeitoNaoDuplicam() throws Exception {
        var ws = new JobService[4];
        for (int i = 0; i < ws.length; i++) { final int n = i; ws[i] = worker(120); ws[i].register(JobService.Kind.RECONCILE_AUTO, j -> { effect("c" + j.id(), "w" + n); return "ok"; }); }
        for (int i = 0; i < 40; i++) ws[0].enqueue(org, JobService.Kind.RECONCILE_AUTO, "k" + i, "u@x", "{}", null, 3);
        ExecutorService ex = Executors.newFixedThreadPool(4);
        for (var w : ws) ex.submit(() -> w.drain(1000));
        ex.shutdown(); assertTrue(ex.awaitTermination(60, TimeUnit.SECONDS));
        assertEquals(40, jdbc.sql("SELECT count(*) FROM test_effects").query(Long.class).single());
        assertEquals(40, jdbc.sql("SELECT count(DISTINCT job_key) FROM test_effects").query(Long.class).single());
    }

    @Test void retentativaManualPreservaContadorEHistorico() {
        var a = worker(120);
        a.register(JobService.Kind.RECONCILE_AUTO, j -> { throw new IllegalStateException("falha " + j.attempt()); });
        var q = a.enqueue(org, JobService.Kind.RECONCILE_AUTO, "rt", "u@x", "{}", null, 2);
        a.runOne(); jdbc.sql("UPDATE jobs SET run_after=now() WHERE id=:i").param("i", q.id()).update(); a.runOne();
        assertEquals("FAILED", status(q.id()));
        assertEquals(2, attempts(q.id()));
        assertTrue(a.retry(org, q.id()));
        assertEquals(2, attempts(q.id()), "o contador nao pode ser zerado");
        assertEquals(4, jdbc.sql("SELECT max_attempts FROM jobs WHERE id=:i").param("i", q.id()).query(Integer.class).single());
        a.runOne();
        assertEquals(3, attempts(q.id()));
        assertEquals(3, jdbc.sql("SELECT count(*) FROM job_attempts WHERE job_id=:i").param("i", q.id()).query(Long.class).single(), "sem violar UNIQUE(job_id, attempt)");
        jdbc.sql("UPDATE jobs SET run_after=now() WHERE id=:i").param("i", q.id()).update(); a.runOne();
        assertEquals("FAILED", status(q.id()));
        assertTrue(a.retry(org, q.id())); a.runOne();
        assertEquals(5, attempts(q.id()));
        assertEquals(2, jdbc.sql("SELECT manual_retries FROM jobs WHERE id=:i").param("i", q.id()).query(Integer.class).single());
        assertEquals(5, a.attempts(org, q.id()).size());
        assertFalse(a.retry(org, q.id() + 999), "so job da propria organizacao");
    }

    @Test void historicoDeTentativasNaoPodeSerApagadoNemReescrito() {
        var a = worker(120);
        a.register(JobService.Kind.RECONCILE_AUTO, j -> "ok");
        var q = a.enqueue(org, JobService.Kind.RECONCILE_AUTO, "h", "u@x", "{}", null, 3);
        a.runOne();
        assertThrows(Exception.class, () -> jdbc.sql("DELETE FROM job_attempts WHERE job_id=:i").param("i", q.id()).update());
        assertThrows(Exception.class, () -> jdbc.sql("UPDATE job_attempts SET outcome='FAILED' WHERE job_id=:i").param("i", q.id()).update());
    }

    @Test void mesmaChaveComConteudoDiferenteERejeitada() {
        var a = worker(120);
        var p1 = a.enqueue(org, JobService.Kind.IMPORT_STATEMENT, "dup", "u@x", "{\"arquivo\":\"a.csv\"}", "AAA".getBytes(), 3);
        var igual = a.enqueue(org, JobService.Kind.IMPORT_STATEMENT, "dup", "u@x", "{\"arquivo\":\"a.csv\"}", "AAA".getBytes(), 3);
        assertFalse(igual.created()); assertEquals(p1.id(), igual.id());
        assertThrows(JobService.IdempotencyConflictException.class, () -> a.enqueue(org, JobService.Kind.IMPORT_STATEMENT, "dup", "u@x", "{\"arquivo\":\"a.csv\"}", "BBB".getBytes(), 3));
        assertThrows(JobService.IdempotencyConflictException.class, () -> a.enqueue(org, JobService.Kind.RECONCILE_AUTO, "dup", "u@x", "{}", null, 3));
        assertEquals(1, a.count(org, null));
    }

    @Test void mensagensDeErroSaoSanitizadas() {
        var a = worker(120);
        a.register(JobService.Kind.RECONCILE_AUTO, j -> { throw new IllegalStateException("falha em jdbc:postgresql://db.exemplo:5432/x user ana@exemplo.com senha=abc123 /var/app/dados/arq.csv conta 123456789"); });
        var q = a.enqueue(org, JobService.Kind.RECONCILE_AUTO, "san", "u@x", "{}", null, 1);
        a.runOne();
        String e = jdbc.sql("SELECT last_error FROM jobs WHERE id=:i").param("i", q.id()).query(String.class).single();
        for (String proibido : new String[] { "jdbc:", "ana@", "abc123", "/var/app", "123456789", "db.exemplo" }) assertFalse(e.contains(proibido), e);
        assertTrue(JobService.sanitize(new RuntimeException("SQL [insert into x] erro de coluna secreta")).startsWith("Erro interno"));
        assertTrue(JobService.sanitize(new IllegalStateException("x", new RuntimeException("causa"))).startsWith("Erro interno"));
    }

    @Test void importacaoRepetidaEFalhaPermanenteSemRepetirEmLoop() {
        var a = worker(120);
        a.register(JobService.Kind.IMPORT_STATEMENT, j -> { throw new JobService.PermanentFailure("este arquivo ja foi importado"); });
        var q = a.enqueue(org, JobService.Kind.IMPORT_STATEMENT, "perm", "u@x", "{\"arquivo\":\"a.csv\"}", "x".getBytes(), 3);
        a.runOne();
        assertEquals("FAILED", status(q.id()));
        assertEquals(1, attempts(q.id()));
    }

    @Test void retencaoDescartaArquivoDeJobFalhoAntigoEImpedeRepeticao() {
        var a = worker(120);
        a.register(JobService.Kind.IMPORT_STATEMENT, j -> { throw new JobService.PermanentFailure("falha"); });
        var q = a.enqueue(org, JobService.Kind.IMPORT_STATEMENT, "ret", "u@x", "{\"arquivo\":\"a.csv\"}", "dados".getBytes(), 3);
        a.runOne();
        assertEquals(0, a.purgeStalePayloads(7), "recente nao e descartado");
        jdbc.sql("UPDATE jobs SET finished_at = now() - interval '8 days' WHERE id=:i").param("i", q.id()).update();
        assertEquals(1, a.purgeStalePayloads(7));
        assertNull(jdbc.sql("SELECT payload FROM jobs WHERE id=:i").param("i", q.id()).query(byte[].class).optional().orElse(null));
        assertFalse(a.retry(org, q.id()), "sem arquivo nao ha o que repetir");
    }

    @Test void sucessoApagaOArquivoBruto() {
        var a = worker(120);
        a.register(JobService.Kind.IMPORT_STATEMENT, j -> "ok");
        var q = a.enqueue(org, JobService.Kind.IMPORT_STATEMENT, "okp", "u@x", "{\"arquivo\":\"a.csv\"}", "dados".getBytes(), 3);
        a.runOne();
        assertEquals(0, jdbc.sql("SELECT count(*) FROM jobs WHERE id=:i AND payload IS NOT NULL").param("i", q.id()).query(Long.class).single());
    }
}
