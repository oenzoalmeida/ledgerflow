package dev.oenzoalmeida.ledgerflow.reconciliation;

import dev.oenzoalmeida.ledgerflow.ledger.LedgerException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import javax.sql.DataSource;

/** Persistencia de pares conciliados. As constraints UNIQUE arbitram concorrencia: ninguem concilia duas vezes. */
public class MatchStore {
    private final DataSource ds;
    public MatchStore(DataSource ds) { this.ds = ds; }

    /** @return true se confirmou; false se a transacao ou o lancamento ja estavam conciliados. */
    public boolean confirm(long org, long bankTxId, long entryId, String status, double score) {
        String sql = "INSERT INTO reconciliation_matches(organization_id, bank_transaction_id, journal_entry_id, status, score) VALUES (?,?,?,?,?)";
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, org); ps.setLong(2, bankTxId); ps.setLong(3, entryId); ps.setString(4, status);
            ps.setBigDecimal(5, java.math.BigDecimal.valueOf(score).setScale(3, java.math.RoundingMode.HALF_EVEN));
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) return false;
            if ("23503".equals(e.getSQLState())) throw new LedgerException(LedgerException.Kind.NOT_FOUND, "transacao ou lancamento de outra organizacao ou inexistente");
            throw new LedgerException(LedgerException.Kind.INVALID, "erro de persistencia (" + e.getSQLState() + ")");
        }
    }
}
