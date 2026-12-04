package dev.oenzoalmeida.ledgerflow.jobs;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Consulta a fila a cada poucos segundos. Roda dentro da propria aplicacao; varias instancias podem coexistir (SKIP LOCKED).
 * Encerramento seguro: nao aceita novas passadas e espera o job em curso terminar (ate o prazo); se estourar, a reserva
 * expira e outro worker recupera o job sem duplicar efeito.
 */
public class JobWorker implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(JobWorker.class);
    private final JobService jobs;
    private final int pollSeconds;
    private final int graceSeconds;
    private final int payloadRetentionDays;
    private ScheduledExecutorService ex;
    private long lastPurge;
    public JobWorker(JobService jobs, int pollSeconds) { this(jobs, pollSeconds, 25, 7); }
    public JobWorker(JobService jobs, int pollSeconds, int graceSeconds, int payloadRetentionDays) {
        this.jobs = jobs; this.pollSeconds = Math.max(1, pollSeconds); this.graceSeconds = graceSeconds; this.payloadRetentionDays = payloadRetentionDays;
    }

    @Override public void start() {
        ex = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "ledgerflow-jobs"); t.setDaemon(true); return t; });
        ex.scheduleWithFixedDelay(this::tick, 1, pollSeconds, TimeUnit.SECONDS);
    }
    /** Pede uma passada imediata (apos enfileirar). */
    public void kick() { if (ex != null && !ex.isShutdown()) ex.execute(this::tick); }
    private void tick() {
        try {
            jobs.drain(50);
            if (System.currentTimeMillis() - lastPurge > 3_600_000L) { lastPurge = System.currentTimeMillis(); jobs.purgeStalePayloads(payloadRetentionDays); }
        } catch (RuntimeException e) { log.warn("falha ao processar a fila: {}", e.getClass().getSimpleName()); }
    }
    @Override public void stop() {
        if (ex == null) return;
        ex.shutdown();
        try {
            if (!ex.awaitTermination(graceSeconds, TimeUnit.SECONDS)) { log.warn("worker encerrado antes do fim do job em curso; a reserva expira e o job sera recuperado"); ex.shutdownNow(); }
        } catch (InterruptedException ie) { ex.shutdownNow(); Thread.currentThread().interrupt(); }
    }
    @Override public boolean isRunning() { return ex != null && !ex.isShutdown(); }
}
