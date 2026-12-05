package dev.oenzoalmeida.ledgerflow.dev;

import dev.oenzoalmeida.ledgerflow.LedgerFlowApplication;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.SpringApplication;

/** Execucao local com PostgreSQL embutido e dados de exemplo. Uso: senha em LEDGERFLOW_DEMO_PASSWORD. */
public class DevRunner {
    public static void main(String[] args) throws Exception {
        EmbeddedPostgres pg = EmbeddedPostgres.builder().setPort(54329).start();
        System.setProperty("DATABASE_URL", pg.getJdbcUrl("postgres", "postgres"));
        System.setProperty("DATABASE_USERNAME", "postgres");
        System.setProperty("DATABASE_PASSWORD", "postgres");
        System.setProperty("LEDGERFLOW_DEMO", "true");
        SpringApplication.run(LedgerFlowApplication.class, args);
    }
}
