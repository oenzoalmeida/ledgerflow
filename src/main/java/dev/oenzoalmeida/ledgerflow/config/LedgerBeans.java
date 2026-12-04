package dev.oenzoalmeida.ledgerflow.config;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.imports.ImportService;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService;
import dev.oenzoalmeida.ledgerflow.reconciliation.MatchStore;
import dev.oenzoalmeida.ledgerflow.reconciliation.ReconciliationService;
import dev.oenzoalmeida.ledgerflow.web.DashboardService;
import dev.oenzoalmeida.ledgerflow.web.Queries;
import dev.oenzoalmeida.ledgerflow.web.LedgerReadService;
import dev.oenzoalmeida.ledgerflow.jobs.JobService;
import dev.oenzoalmeida.ledgerflow.jobs.JobWorker;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
public class LedgerBeans {
    @Bean LedgerService ledgerService(DataSource ds) { return new LedgerService(ds); }
    @Bean MatchStore matchStore(DataSource ds) { return new MatchStore(ds); }
    @Bean LedgerReadService ledgerReadService(DataSource ds) { return new LedgerReadService(ds); }
    @Bean AuditService auditService(JdbcClient jdbc) { return new AuditService(jdbc); }
    @Bean ImportService importService(JdbcClient jdbc, AuditService audit) { return new ImportService(jdbc, audit); }
    @Bean ReconciliationService reconciliationService(JdbcClient jdbc, MatchStore matches, AuditService audit) { return new ReconciliationService(jdbc, matches, audit); }
    @Bean DashboardService dashboardService(JdbcClient jdbc, ReconciliationService rec) { return new DashboardService(jdbc, rec); }
    @Bean Queries queries(JdbcClient jdbc) { return new Queries(jdbc); }

    @Bean JobService jobService(JdbcClient jdbc, TransactionTemplate tx, ImportService imports, ReconciliationService rec) {
        var js = new JobService(jdbc, tx);
        js.register(JobService.Kind.IMPORT_STATEMENT, j -> {
            String name = j.name() == null ? "extrato" : j.name();
            var out = imports.confirm(j.org(), j.actor(), name, j.payload(), tx);
            return out.accepted() + " transações importadas, " + out.duplicates() + " duplicadas ignoradas, " + out.rejected() + " linhas rejeitadas";
        });
        js.register(JobService.Kind.RECONCILE_AUTO, j -> rec.confirmAuto(j.org(), j.actor()) + " pares sem ambiguidade confirmados");
        return js;
    }
    @Bean JobWorker jobWorker(JobService jobs, @Value("${ledgerflow.jobs.poll-seconds:2}") int poll, @Value("${ledgerflow.jobs.worker:true}") boolean enabled) {
        return new JobWorker(jobs, enabled ? poll : 3600) { @Override public void start() { if (enabled) super.start(); } };
    }
}
