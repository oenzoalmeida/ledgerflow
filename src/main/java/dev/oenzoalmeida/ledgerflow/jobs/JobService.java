package dev.oenzoalmeida.ledgerflow.jobs;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fila persistente em PostgreSQL (sem infraestrutura externa).
 * - Reserva com FOR UPDATE SKIP LOCKED: dois workers nunca pegam o mesmo job.
 * - Idempotencia por (organizacao, chave): reenviar o mesmo pedido devolve o job existente.
 * - Tentativas limitadas com espera crescente; ao esgotar, o job fica FAILED e o erro fica registrado.
 * - Recuperacao: job RUNNING cujo prazo (locked_until) venceu volta para a fila (ou falha, se esgotou tentativas).
 */
public class JobService {
    public enum Kind { IMPORT_STATEMENT, RECONCILE_AUTO }
    public record Job(long id, long org, String kind, String status, String actor, String params, int attempts, int maxAttempts, String result, String error,
                      java.time.OffsetDateTime createdAt, java.time.OffsetDateTime finishedAt) {}
    public record Claimed(long id, long org, Kind kind, String actor, String params, byte[] payload, int attempt, String name) {}
    public interface Handler { String handle(Claimed job) throws Exception; }
    public record Enqueued(long id, boolean created) {}

    public static final int LEASE_SECONDS = 120;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final String workerId = "w-" + UUID.randomUUID().toString().substring(0, 8);
    private final java.util.Map<Kind, Handler> handlers = new java.util.EnumMap<>(Kind.class);

    public JobService(JdbcClient jdbc, TransactionTemplate tx) { this.jdbc = jdbc; this.tx = tx; }

    public void register(Kind k, Handler h) { handlers.put(k, h); }
    public String workerId() { return workerId; }

    public Enqueued enqueue(long org, Kind kind, String key, String actor, String paramsJson, byte[] payload, int maxAttempts) {
        var id = jdbc.sql("INSERT INTO jobs(organization_id, kind, idempotency_key, actor, params, payload, max_attempts) VALUES (:o,:k,:key,:a,CAST(:p AS jsonb),:pl,:m) "
                + "ON CONFLICT (organization_id, idempotency_key) DO NOTHING RETURNING id")
                .param("o", org).param("k", kind.name()).param("key", key).param("a", actor).param("p", paramsJson).param("pl", payload).param("m", maxAttempts)
                .query(Long.class).optional();
        if (id.isPresent()) return new Enqueued(id.get(), true);
        return new Enqueued(jdbc.sql("SELECT id FROM jobs WHERE organization_id=:o AND idempotency_key=:key").param("o", org).param("key", key).query(Long.class).single(), false);
    }

    /** Devolve a fila os jobs cujo worker sumiu. Retorna quantos foram tratados. */
    public int recoverExpired() {
        return tx.execute(s -> {
            var rows = jdbc.sql("SELECT id, attempts, max_attempts FROM jobs WHERE status='RUNNING' AND locked_until < now() ORDER BY id FOR UPDATE SKIP LOCKED")
                    .query((rs, n) -> new long[] { rs.getLong(1), rs.getInt(2), rs.getInt(3) }).list();
            for (long[] r : rows) {
                jdbc.sql("UPDATE job_attempts SET outcome='ABANDONED', finished_at=now(), error='worker deixou de renovar a reserva' WHERE job_id=:j AND attempt=:a AND outcome='RUNNING'").param("j", r[0]).param("a", (int) r[1]).update();
                if (r[1] >= r[2]) jdbc.sql("UPDATE jobs SET status='FAILED', locked_by=NULL, locked_until=NULL, finished_at=now(), last_error='tentativas esgotadas apos falha do worker' WHERE id=:j").param("j", r[0]).update();
                else jdbc.sql("UPDATE jobs SET status='QUEUED', locked_by=NULL, locked_until=NULL, run_after=now() WHERE id=:j").param("j", r[0]).update();
            }
            return rows.size();
        });
    }

    public Optional<Claimed> claim() {
        return tx.execute(s -> {
            var id = jdbc.sql("SELECT id FROM jobs WHERE status='QUEUED' AND run_after <= now() ORDER BY run_after, id LIMIT 1 FOR UPDATE SKIP LOCKED").query(Long.class).optional();
            if (id.isEmpty()) return Optional.<Claimed>empty();
            var c = jdbc.sql("UPDATE jobs SET status='RUNNING', attempts=attempts+1, locked_by=:w, locked_until=now() + make_interval(secs => :l) WHERE id=:id "
                    + "RETURNING id, organization_id, kind, actor, params::text, payload, attempts, params->>'arquivo'")
                    .param("w", workerId).param("l", LEASE_SECONDS).param("id", id.get())
                    .query((rs, n) -> new Claimed(rs.getLong(1), rs.getLong(2), Kind.valueOf(rs.getString(3)), rs.getString(4), rs.getString(5), rs.getBytes(6), rs.getInt(7), rs.getString(8))).single();
            jdbc.sql("INSERT INTO job_attempts(job_id, attempt, worker) VALUES (:j,:a,:w)").param("j", c.id()).param("a", c.attempt()).param("w", workerId).update();
            return Optional.of(c);
        });
    }

    /** Processa um job. Retorna false se nao havia nada pronto. */
    public boolean runOne() {
        var c = claim();
        if (c.isEmpty()) return false;
        Claimed job = c.get();
        try {
            Handler h = handlers.get(job.kind());
            if (h == null) throw new IllegalStateException("sem tratador para " + job.kind());
            String result = h.handle(job);
            tx.executeWithoutResult(s -> {
                int n = jdbc.sql("UPDATE jobs SET status='SUCCEEDED', result=:r, locked_by=NULL, locked_until=NULL, finished_at=now(), last_error=NULL, payload=NULL "
                        + "WHERE id=:id AND status='RUNNING' AND locked_by=:w AND attempts=:a").param("r", clip(result, 500)).param("id", job.id()).param("w", workerId).param("a", job.attempt()).update();
                if (n == 1) jdbc.sql("UPDATE job_attempts SET outcome='SUCCEEDED', finished_at=now() WHERE job_id=:j AND attempt=:a").param("j", job.id()).param("a", job.attempt()).update();
            });
        } catch (Exception e) {
            String msg = clip(e.getClass().getSimpleName() + ": " + (e.getMessage() == null ? "" : e.getMessage()), 500);
            tx.executeWithoutResult(s -> {
                int n = jdbc.sql("UPDATE jobs SET status = CASE WHEN attempts >= max_attempts THEN 'FAILED' ELSE 'QUEUED' END, "
                        + "finished_at = CASE WHEN attempts >= max_attempts THEN now() ELSE NULL END, "
                        + "run_after = now() + make_interval(secs => LEAST(300, 5 * power(2, attempts - 1)::int)), locked_by=NULL, locked_until=NULL, last_error=:e "
                        + "WHERE id=:id AND status='RUNNING' AND locked_by=:w AND attempts=:a").param("e", msg).param("id", job.id()).param("w", workerId).param("a", job.attempt()).update();
                if (n == 1) jdbc.sql("UPDATE job_attempts SET outcome='FAILED', finished_at=now(), error=:e WHERE job_id=:j AND attempt=:a").param("e", msg).param("j", job.id()).param("a", job.attempt()).update();
            });
        }
        return true;
    }

    public int drain(int max) {
        recoverExpired();
        int n = 0;
        while (n < max && runOne()) n++;
        return n;
    }

    public List<Job> list(long org, String status, int page, int size) {
        String w = status == null || status.isBlank() ? "" : " AND status=:s";
        var q = jdbc.sql("SELECT id, organization_id, kind, status, actor, params::text, attempts, max_attempts, result, last_error, created_at, finished_at FROM jobs WHERE organization_id=:o" + w
                + " ORDER BY id DESC LIMIT :l OFFSET :f").param("o", org).param("l", size).param("f", (Math.max(1, page) - 1) * size);
        if (!w.isEmpty()) q = q.param("s", status);
        return q.query((rs, n) -> new Job(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getInt(7), rs.getInt(8), rs.getString(9), rs.getString(10),
                rs.getObject(11, java.time.OffsetDateTime.class), rs.getObject(12, java.time.OffsetDateTime.class))).list();
    }

    public long count(long org, String status) {
        String w = status == null || status.isBlank() ? "" : " AND status=:s";
        var q = jdbc.sql("SELECT count(*) FROM jobs WHERE organization_id=:o" + w).param("o", org);
        if (!w.isEmpty()) q = q.param("s", status);
        return q.query(Long.class).single();
    }

    /** Recoloca um job FAILED na fila (acao explicita de quem tem permissao de escrita). */
    public boolean retry(long org, long id) {
        return jdbc.sql("UPDATE jobs SET status='QUEUED', attempts=0, run_after=now(), finished_at=NULL, last_error=NULL WHERE id=:id AND organization_id=:o AND status='FAILED'")
                .param("id", id).param("o", org).update() == 1;
    }

    static String clip(String s, int n) { return s == null ? null : s.length() <= n ? s : s.substring(0, n); }
}
