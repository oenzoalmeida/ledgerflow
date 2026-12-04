package dev.oenzoalmeida.ledgerflow.jobs;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fila persistente em PostgreSQL (sem infraestrutura externa).
 * - Reserva com FOR UPDATE SKIP LOCKED: dois workers nunca pegam o mesmo job.
 * - Renovacao da reserva (heartbeat) enquanto o worker executa; se a reserva for perdida, o worker descarta o resultado.
 * - Fencing: o numero da tentativa e o token. O efeito de negocio e a confirmacao do job acontecem na MESMA transacao,
 *   e a confirmacao so vale se o job ainda pertence a este worker e a esta tentativa; senao tudo e revertido.
 * - Idempotencia: por (organizacao, chave) com comparacao do conteudo do pedido (conflito e rejeitado) e, nos efeitos,
 *   pelas restricoes UNIQUE do dominio (arquivo por SHA-256, par conciliado).
 * - Tentativas limitadas com espera crescente. A retentativa manual NUNCA zera o contador: soma um novo orcamento.
 */
public class JobService {
    private static final Logger log = LoggerFactory.getLogger(JobService.class);
    public enum Kind { IMPORT_STATEMENT, RECONCILE_AUTO }
    public record Job(long id, long org, String kind, String status, String actor, String params, int attempts, int maxAttempts, String result, String error,
                      java.time.OffsetDateTime createdAt, java.time.OffsetDateTime finishedAt) {}
    public record Claimed(long id, long org, Kind kind, String actor, String params, byte[] payload, int attempt, String name) {}
    public interface Handler { String handle(Claimed job) throws Exception; }
    public record Enqueued(long id, boolean created) {}
    public record Attempt(int attempt, String worker, String outcome, String error, java.time.OffsetDateTime startedAt, java.time.OffsetDateTime finishedAt) {}

    /** Mesma chave de idempotencia com conteudo diferente. */
    public static class IdempotencyConflictException extends RuntimeException {
        public IdempotencyConflictException(String m) { super(m); }
    }
    /** A reserva foi perdida: este worker nao pode mais confirmar o job. */
    public static class LeaseLostException extends RuntimeException {
        public LeaseLostException(String m) { super(m); }
    }
    /** Falha que nao adianta repetir (ex.: arquivo ja importado). */
    public static class PermanentFailure extends RuntimeException {
        public PermanentFailure(String m) { super(m); }
    }

    public static final int LEASE_SECONDS = 120;
    private static final ScheduledExecutorService HEARTBEAT = Executors.newScheduledThreadPool(2, r -> { Thread t = new Thread(r, "ledgerflow-heartbeat"); t.setDaemon(true); return t; });

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final double leaseSeconds;
    private final String workerId = "w-" + UUID.randomUUID().toString().substring(0, 8);
    private final java.util.Map<Kind, Handler> handlers = new java.util.EnumMap<>(Kind.class);
    /** Gancho de teste: roda depois do efeito de negocio e antes da confirmacao do job, dentro da transacao. */
    volatile Runnable beforeCompleteHook;

    public JobService(JdbcClient jdbc, TransactionTemplate tx) { this(jdbc, tx, LEASE_SECONDS); }
    public JobService(JdbcClient jdbc, TransactionTemplate tx, double leaseSeconds) { this.jdbc = jdbc; this.tx = tx; this.leaseSeconds = Math.max(0.5, leaseSeconds); }

    public void register(Kind k, Handler h) { handlers.put(k, h); }
    public String workerId() { return workerId; }

    public static String fingerprint(Kind kind, String params, byte[] payload) {
        return sha256((kind.name() + "\n" + (params == null ? "" : params) + "\n" + (payload == null ? "" : sha256(payload))).getBytes(StandardCharsets.UTF_8));
    }

    public Enqueued enqueue(long org, Kind kind, String key, String actor, String paramsJson, byte[] payload, int maxAttempts) {
        return enqueue(org, kind, key, actor, paramsJson, payload, maxAttempts, fingerprint(kind, paramsJson, payload));
    }

    /** O fingerprint representa o conteudo do pedido; a mesma chave com outro fingerprint e rejeitada. */
    public Enqueued enqueue(long org, Kind kind, String key, String actor, String paramsJson, byte[] payload, int maxAttempts, String fingerprint) {
        int budget = Math.max(1, Math.min(10, maxAttempts));
        var id = jdbc.sql("INSERT INTO jobs(organization_id, kind, idempotency_key, actor, params, payload, max_attempts, attempt_budget, request_hash) VALUES (:o,:k,:key,:a,CAST(:p AS jsonb),:pl,:m,:m,:h) "
                + "ON CONFLICT (organization_id, idempotency_key) DO NOTHING RETURNING id")
                .param("o", org).param("k", kind.name()).param("key", key).param("a", actor).param("p", paramsJson).param("pl", payload).param("m", budget).param("h", fingerprint)
                .query(Long.class).optional();
        if (id.isPresent()) return new Enqueued(id.get(), true);
        var ex = jdbc.sql("SELECT id, request_hash, kind FROM jobs WHERE organization_id=:o AND idempotency_key=:key").param("o", org).param("key", key)
                .query((rs, n) -> new Object[] { rs.getLong(1), rs.getString(2), rs.getString(3) }).single();
        String oldHash = ((String) ex[1]);
        if (!kind.name().equals(ex[2]) || (oldHash != null && !oldHash.trim().equals(fingerprint)))
            throw new IdempotencyConflictException("a chave de idempotência já foi usada com um conteúdo diferente");
        return new Enqueued((Long) ex[0], false);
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
            var id = jdbc.sql("SELECT id FROM jobs WHERE status='QUEUED' AND run_after <= now() AND attempts < max_attempts ORDER BY run_after, id LIMIT 1 FOR UPDATE SKIP LOCKED").query(Long.class).optional();
            if (id.isEmpty()) return Optional.<Claimed>empty();
            var c = jdbc.sql("UPDATE jobs SET status='RUNNING', attempts=attempts+1, locked_by=:w, locked_until=now() + make_interval(secs => :l) WHERE id=:id "
                    + "RETURNING id, organization_id, kind, actor, params::text, payload, attempts, params->>'arquivo'")
                    .param("w", workerId).param("l", leaseSeconds).param("id", id.get())
                    .query((rs, n) -> new Claimed(rs.getLong(1), rs.getLong(2), Kind.valueOf(rs.getString(3)), rs.getString(4), rs.getString(5), rs.getBytes(6), rs.getInt(7), rs.getString(8))).single();
            jdbc.sql("INSERT INTO job_attempts(job_id, attempt, worker) VALUES (:j,:a,:w)").param("j", c.id()).param("a", c.attempt()).param("w", workerId).update();
            return Optional.of(c);
        });
    }

    /** Renova a reserva. Falso se este worker nao e mais o dono da tentativa. */
    boolean renew(Claimed job) {
        return jdbc.sql("UPDATE jobs SET locked_until = now() + make_interval(secs => :l) WHERE id=:id AND status='RUNNING' AND locked_by=:w AND attempts=:a")
                .param("l", leaseSeconds).param("id", job.id()).param("w", workerId).param("a", job.attempt()).update() == 1;
    }

    /** Processa um job. Retorna false se nao havia nada pronto. */
    public boolean runOne() {
        var c = claim();
        if (c.isEmpty()) return false;
        Claimed job = c.get();
        AtomicBoolean lost = new AtomicBoolean(false);
        long periodMs = Math.max(100, (long) (leaseSeconds * 1000 / 3));
        ScheduledFuture<?> hb = HEARTBEAT.scheduleWithFixedDelay(() -> {
            try { if (!renew(job)) lost.set(true); } catch (RuntimeException e) { log.warn("falha ao renovar reserva do job {}", job.id()); }
        }, periodMs, periodMs, TimeUnit.MILLISECONDS);
        try {
            Handler h = handlers.get(job.kind());
            if (h == null) throw new PermanentFailure("sem tratador para " + job.kind());
            // Efeito de negocio e confirmacao na mesma transacao: ou os dois acontecem, ou nenhum.
            tx.executeWithoutResult(s -> {
                String result;
                try { result = h.handle(job); }
                catch (RuntimeException e) { throw e; }
                catch (Exception e) { throw new IllegalStateException(e); }
                Runnable hook = beforeCompleteHook;
                if (hook != null) hook.run();
                if (lost.get()) throw new LeaseLostException("reserva perdida durante a execucao");
                // Fencing: bloqueia a linha do job e confere dono e tentativa antes de confirmar.
                var owned = jdbc.sql("SELECT 1 FROM jobs WHERE id=:id AND status='RUNNING' AND locked_by=:w AND attempts=:a FOR UPDATE")
                        .param("id", job.id()).param("w", workerId).param("a", job.attempt()).query(Integer.class).optional();
                if (owned.isEmpty()) throw new LeaseLostException("o job foi reatribuido a outro worker");
                jdbc.sql("UPDATE jobs SET status='SUCCEEDED', result=:r, locked_by=NULL, locked_until=NULL, finished_at=now(), last_error=NULL, payload=NULL WHERE id=:id")
                        .param("r", clip(result, 500)).param("id", job.id()).update();
                jdbc.sql("UPDATE job_attempts SET outcome='SUCCEEDED', finished_at=now() WHERE job_id=:j AND attempt=:a AND outcome='RUNNING'").param("j", job.id()).param("a", job.attempt()).update();
            });
        } catch (LeaseLostException e) {
            log.warn("job {} tentativa {}: {}; efeito descartado", job.id(), job.attempt(), e.getMessage());
        } catch (Exception e) {
            log.warn("job {} tentativa {} falhou: {}", job.id(), job.attempt(), e.toString());
            fail(job, e);
        } finally {
            hb.cancel(false);
        }
        return true;
    }

    private void fail(Claimed job, Exception e) {
        String msg = sanitize(e);
        boolean permanent = e instanceof PermanentFailure;
        tx.executeWithoutResult(s -> {
            int n = jdbc.sql("UPDATE jobs SET status = CASE WHEN :perm OR attempts >= max_attempts THEN 'FAILED' ELSE 'QUEUED' END, "
                    + "finished_at = CASE WHEN :perm OR attempts >= max_attempts THEN now() ELSE NULL END, "
                    + "run_after = now() + make_interval(secs => LEAST(300, 5 * power(2, LEAST(attempts, 10) - 1)::int)), locked_by=NULL, locked_until=NULL, last_error=:e "
                    + "WHERE id=:id AND status='RUNNING' AND locked_by=:w AND attempts=:a").param("perm", permanent).param("e", msg).param("id", job.id()).param("w", workerId).param("a", job.attempt()).update();
            if (n == 1) jdbc.sql("UPDATE job_attempts SET outcome='FAILED', finished_at=now(), error=:e WHERE job_id=:j AND attempt=:a AND outcome='RUNNING'").param("e", msg).param("j", job.id()).param("a", job.attempt()).update();
        });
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

    public List<Attempt> attempts(long org, long jobId) {
        return jdbc.sql("SELECT a.attempt, a.worker, a.outcome, a.error, a.started_at, a.finished_at FROM job_attempts a JOIN jobs j ON j.id=a.job_id WHERE j.organization_id=:o AND j.id=:j ORDER BY a.attempt")
                .param("o", org).param("j", jobId)
                .query((rs, n) -> new Attempt(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getObject(5, java.time.OffsetDateTime.class), rs.getObject(6, java.time.OffsetDateTime.class))).list();
    }

    public long count(long org, String status) {
        String w = status == null || status.isBlank() ? "" : " AND status=:s";
        var q = jdbc.sql("SELECT count(*) FROM jobs WHERE organization_id=:o" + w).param("o", org);
        if (!w.isEmpty()) q = q.param("s", status);
        return q.query(Long.class).single();
    }

    /**
     * Recoloca um job FAILED na fila (acao explicita de quem tem permissao de escrita).
     * O contador de tentativas continua de onde parou e o teto sobe pelo orcamento original; o historico fica intacto.
     * Importacao cujo arquivo ja foi descartado pela retencao nao pode ser repetida.
     */
    public boolean retry(long org, long id) {
        return jdbc.sql("UPDATE jobs SET status='QUEUED', max_attempts = attempts + attempt_budget, manual_retries = manual_retries + 1, run_after=now(), finished_at=NULL, last_error=NULL "
                + "WHERE id=:id AND organization_id=:o AND status='FAILED' AND (kind <> 'IMPORT_STATEMENT' OR payload IS NOT NULL)")
                .param("id", id).param("o", org).update() == 1;
    }

    /** Retencao: descarta o arquivo bruto de importacoes que falharam ha mais de N dias. Sucesso ja apaga na conclusao. */
    public int purgeStalePayloads(int days) {
        return jdbc.sql("UPDATE jobs SET payload=NULL, payload_purged_at=now() WHERE payload IS NOT NULL AND status='FAILED' AND finished_at < now() - make_interval(days => :d)")
                .param("d", Math.max(1, days)).update();
    }

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+");
    private static final Pattern URLISH = Pattern.compile("(?i)(jdbc:[^\\s]+|https?://[^\\s]+)");
    private static final Pattern PATHISH = Pattern.compile("(/[A-Za-z0-9._-]+){2,}");
    private static final Pattern LONGNUM = Pattern.compile("\\d{7,}");
    private static final Pattern SECRETISH = Pattern.compile("(?i)(password|senha|token|secret|authorization|bearer)\\s*[=:]\\s*\\S+");

    /** Mensagem segura para guardar e exibir: so texto de dominio, sem e-mail, URL, caminho, numero longo ou segredo. */
    public static String sanitize(Throwable e) {
        if (e instanceof LeaseLostException) return "reserva perdida";
        boolean domain = e instanceof PermanentFailure || e instanceof IllegalArgumentException || e instanceof IllegalStateException
                || e instanceof dev.oenzoalmeida.ledgerflow.ledger.LedgerException;
        if (!domain || e.getMessage() == null || e.getCause() != null)
            return "Erro interno ao processar. Detalhes técnicos ficam apenas no registro do servidor.";
        String m = e.getMessage();
        m = SECRETISH.matcher(m).replaceAll("[removido]");
        m = URLISH.matcher(m).replaceAll("[removido]");
        m = EMAIL.matcher(m).replaceAll("[removido]");
        m = PATHISH.matcher(m).replaceAll("[removido]");
        m = LONGNUM.matcher(m).replaceAll("[removido]");
        m = m.replaceAll("[\\p{Cntrl}]", " ").trim();
        return clip(m.isEmpty() ? "Falha ao processar." : m, 300);
    }

    static String sha256(byte[] b) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    static String clip(String s, int n) { return s == null ? null : s.length() <= n ? s : s.substring(0, n); }
}
