package dev.oenzoalmeida.ledgerflow.reconciliation;

import dev.oenzoalmeida.ledgerflow.ledger.LedgerException;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Persistencia de pares conciliados. As constraints UNIQUE arbitram concorrencia: ninguem concilia duas vezes.
 * Usa ON CONFLICT DO NOTHING, entao participa de uma transacao externa (ex.: a confirmacao de um job) sem aborta-la.
 */
public class MatchStore {
    private final JdbcClient jdbc;
    public MatchStore(DataSource ds) { this.jdbc = JdbcClient.create(ds); }
    public MatchStore(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** @return true se confirmou; false se a transacao ou o lancamento ja estavam conciliados. */
    public boolean confirm(long org, long bankTxId, long entryId, String status, double score) {
        try {
            int n = jdbc.sql("INSERT INTO reconciliation_matches(organization_id, bank_transaction_id, journal_entry_id, status, score) VALUES (:o,:b,:e,:s,:sc) ON CONFLICT DO NOTHING")
                    .param("o", org).param("b", bankTxId).param("e", entryId).param("s", status)
                    .param("sc", java.math.BigDecimal.valueOf(score).setScale(3, java.math.RoundingMode.HALF_EVEN)).update();
            return n == 1;
        } catch (DataAccessException e) {
            String state = e.getMostSpecificCause() instanceof java.sql.SQLException se ? se.getSQLState() : null;
            if ("23503".equals(state)) throw new LedgerException(LedgerException.Kind.NOT_FOUND, "transacao ou lancamento de outra organizacao ou inexistente");
            if ("P0006".equals(state)) throw new LedgerException(LedgerException.Kind.INVALID, "valores diferentes: o banco recusa conciliar valores que nao batem");
            throw new LedgerException(LedgerException.Kind.INVALID, "erro de persistencia");
        }
    }
}
