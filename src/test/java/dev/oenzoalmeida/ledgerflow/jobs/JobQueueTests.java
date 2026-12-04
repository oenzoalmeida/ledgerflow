package dev.oenzoalmeida.ledgerflow.jobs;

import static org.junit.jupiter.api.Assertions.*;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Fila persistente contra PostgreSQL real: idempotencia, concorrencia, tentativas limitadas e recuperacao. */
@SpringBootTest
class JobQueueTests {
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

    @Autowired JobService jobs;
    @Autowired JdbcClient jdbc;
    long org;
    final AtomicInteger runs = new AtomicInteger();

    @BeforeEach void setup() {
        jdbc.sql("DELETE FROM job_attempts").update(); jdbc.sql("DELETE FROM jobs").update();
        org = jdbc.sql("INSERT INTO organizations(name) VALUES (:n) RETURNING id").param("n", "Fila " + System.nanoTime()).query(Long.class).single();
        runs.set(0);
    }

    @Test void mesmaChaveNaoCriaDoisJobs() {
        var a = jobs.enqueue(org, JobService.Kind.RECONCILE_AUTO, "k1", "a@x", "{}", null, 3);
        var b = jobs.enqueue(org, JobService.Kind.RECONCILE_AUTO, "k1", "a@x", "{}", null, 3);
        assertTrue(a.created()); assertFalse(b.created()); assertEquals(a.id(), b.id());
        assertEquals(1, jobs.count(org, null));
    }

    @Test void workersConcorrentesProcessamCadaJobUmaVez() throws Exception {
        var seen = Collections.synchronizedList(new ArrayList<Long>());
        jobs.register(JobService.Kind.RECONCILE_AUTO, j -> { seen.add(j.id()); Thread.sleep(5); return "ok"; });
        for (int i = 0; i < 60; i++) jobs.enqueue(org, JobService.Kind.RECONCILE_AUTO, "c" + i, "a@x", "{}", null, 3);
        ExecutorService ex = Executors.newFixedThreadPool(6);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < 6; i++) fs.add(ex.submit(() -> jobs.drain(1000)));
        for (var f : fs) f.get(60, TimeUnit.SECONDS);
        ex.shutdown();
        assertEquals(60, seen.size());
        assertEquals(60, seen.stream().distinct().count(), "nenhum job pode rodar duas vezes");
        assertEquals(60, jobs.count(org, "SUCCEEDED"));
    }

    @Test void falhaTemTentativasLimitadasERegistraErro() {
        jobs.register(JobService.Kind.RECONCILE_AUTO, j -> { runs.incrementAndGet(); throw new IllegalStateException("quebrou"); });
        var q = jobs.enqueue(org, JobService.Kind.RECONCILE_AUTO, "f1", "a@x", "{}", null, 2);
        jobs.runOne();
        assertEquals("QUEUED", status(q.id()), "primeira falha volta para a fila com espera");
        jdbc.sql("UPDATE jobs SET run_after=now() WHERE id=:i").param("i", q.id()).update();
        jobs.runOne();
        assertEquals("FAILED", status(q.id()));
        assertEquals(2, runs.get());
        assertFalse(jobs.runOne(), "job falho nao e reprocessado sozinho");
        assertEquals(2, jdbc.sql("SELECT count(*) FROM job_attempts WHERE job_id=:i AND outcome='FAILED'").param("i", q.id()).query(Long.class).single());
        assertTrue(jdbc.sql("SELECT last_error FROM jobs WHERE id=:i").param("i", q.id()).query(String.class).single().contains("quebrou"));
        assertTrue(jobs.retry(org, q.id()));
        assertEquals("QUEUED", status(q.id()));
    }

    @Test void jobDeWorkerQueMorreuVoltaParaAFila() {
        jobs.register(JobService.Kind.RECONCILE_AUTO, j -> { runs.incrementAndGet(); return "ok"; });
        var q = jobs.enqueue(org, JobService.Kind.RECONCILE_AUTO, "r1", "a@x", "{}", null, 3);
        assertTrue(jobs.claim().isPresent());
        assertEquals("RUNNING", status(q.id()));
        assertEquals(0, jobs.recoverExpired(), "reserva ainda valida");
        jdbc.sql("UPDATE jobs SET locked_until = now() - interval '1 second' WHERE id=:i").param("i", q.id()).update();
        assertEquals(1, jobs.recoverExpired());
        assertEquals("QUEUED", status(q.id()));
        assertTrue(jobs.runOne());
        assertEquals("SUCCEEDED", status(q.id()));
        assertEquals(1, runs.get());
        assertEquals(1, jdbc.sql("SELECT count(*) FROM job_attempts WHERE job_id=:i AND outcome='ABANDONED'").param("i", q.id()).query(Long.class).single());
    }

    @Test void recuperacaoRespeitaLimiteDeTentativas() {
        var q = jobs.enqueue(org, JobService.Kind.RECONCILE_AUTO, "r2", "a@x", "{}", null, 1);
        jobs.claim();
        jdbc.sql("UPDATE jobs SET locked_until = now() - interval '1 second' WHERE id=:i").param("i", q.id()).update();
        jobs.recoverExpired();
        assertEquals("FAILED", status(q.id()));
    }

    String status(long id) { return jdbc.sql("SELECT status FROM jobs WHERE id=:i").param("i", id).query(String.class).single(); }
}
