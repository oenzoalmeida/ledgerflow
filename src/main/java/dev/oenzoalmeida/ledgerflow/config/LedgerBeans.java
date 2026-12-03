package dev.oenzoalmeida.ledgerflow.config;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.imports.ImportService;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerService;
import dev.oenzoalmeida.ledgerflow.reconciliation.MatchStore;
import dev.oenzoalmeida.ledgerflow.reconciliation.ReconciliationService;
import dev.oenzoalmeida.ledgerflow.web.LedgerReadService;
import javax.sql.DataSource;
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
}
