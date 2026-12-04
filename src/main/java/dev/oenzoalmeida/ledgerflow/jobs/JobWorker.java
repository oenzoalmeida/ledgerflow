package dev.oenzoalmeida.ledgerflow.jobs;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/** Consulta a fila a cada poucos segundos. Roda dentro da propria aplicacao; varias instancias podem coexistir (SKIP LOCKED). */
public class JobWorker implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(JobWorker.class);
    private final JobService jobs;
    private final int pollSeconds;
    private ScheduledExecutorService ex;
    public JobWorker(JobService jobs, int pollSeconds) { this.jobs = jobs; this.pollSeconds = Math.max(1, pollSeconds); }

    @Override public void start() {
        ex = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "ledgerflow-jobs"); t.setDaemon(true); return t; });
        ex.scheduleWithFixedDelay(this::tick, 1, pollSeconds, TimeUnit.SECONDS);
    }
    /** Pede uma passada imediata (apos enfileirar). */
    public void kick() { if (ex != null && !ex.isShutdown()) ex.execute(this::tick); }
    private void tick() {
        try { jobs.drain(50); } catch (RuntimeException e) { log.warn("falha ao processar a fila: {}", e.getClass().getSimpleName()); }
    }
    @Override public void stop() { if (ex != null) ex.shutdownNow(); }
    @Override public boolean isRunning() { return ex != null && !ex.isShutdown(); }
}
