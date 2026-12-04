package dev.oenzoalmeida.ledgerflow.ledger;

import dev.oenzoalmeida.ledgerflow.money.Money;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

/**
 * Livro contabil por partidas dobradas. Toda consulta recebe a organizacao explicitamente.
 * Lancamentos sao imutaveis (triggers no banco); correcao so por estorno rastreavel.
 */
public class LedgerService {
    public enum Side { D, C }
    public record Line(long accountId, Side side, Money amount) {}
    public record Posted(long entryId, boolean replayed) {}

    public static final int MAX_LINES = 50;
    private final DataSource ds;

    public LedgerService(DataSource ds) { this.ds = ds; }

    public Posted post(long org, String idempotencyKey, LocalDate date, String description, String externalRef, List<Line> lines) {
        validate(lines);
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw new LedgerException(LedgerException.Kind.INVALID, "chave de idempotencia obrigatoria");
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            try {
                Long existing = findByKey(c, org, idempotencyKey);
                if (existing != null) { c.rollback(); return new Posted(existing, true); }
                long id = insertEntry(c, org, idempotencyKey, date, description, externalRef, null);
                insertLines(c, org, id, lines);
                c.commit();
                return new Posted(id, false);
            } catch (SQLException e) {
                c.rollback();
                if ("23505".equals(e.getSQLState())) {
                    try (Connection c2 = ds.getConnection()) {
                        Long again = findByKey(c2, org, idempotencyKey);
                        if (again != null) return new Posted(again, true);
                    }
                }
                throw translate(e);
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    /** Estorno: novo lancamento com linhas invertidas, ligado ao original. Cada lancamento so pode ser estornado uma vez. */
    public Posted reverse(long org, long entryId, String idempotencyKey, LocalDate date, String reason) {
        try (Connection c = ds.getConnection()) {
            c.setAutoCommit(false);
            try {
                Long existing = findByKey(c, org, idempotencyKey);
                if (existing != null) { c.rollback(); return new Posted(existing, true); }
                List<Line> original = loadLines(c, org, entryId);
                if (original.isEmpty()) throw new LedgerException(LedgerException.Kind.NOT_FOUND, "lancamento inexistente nesta organizacao");
                long id = insertEntry(c, org, idempotencyKey, date, "Estorno: " + reason, null, entryId);
                List<Line> inverted = new ArrayList<>();
                for (Line l : original) inverted.add(new Line(l.accountId(), l.side() == Side.D ? Side.C : Side.D, l.amount()));
                insertLines(c, org, id, inverted);
                c.commit();
                return new Posted(id, false);
            } catch (SQLException e) {
                c.rollback();
                if ("23505".equals(e.getSQLState()) && String.valueOf(e.getMessage()).contains("reversal_of_id"))
                    throw new LedgerException(LedgerException.Kind.ALREADY_REVERSED, "lancamento ja estornado");
                throw translate(e);
            } catch (LedgerException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    /** Saldo = debitos - creditos da conta (positivo em contas de natureza devedora). */
    public Money balance(long org, long accountId) {
        String sql = "SELECT COALESCE(SUM(CASE side WHEN 'D' THEN amount ELSE -amount END),0) FROM journal_lines WHERE organization_id=? AND account_id=?";
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, org);
            ps.setLong(2, accountId);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return Money.of(rs.getBigDecimal(1)); }
        } catch (SQLException e) { throw translate(e); }
    }

    public List<Line> lines(long org, long entryId) {
        try (Connection c = ds.getConnection()) { return loadLines(c, org, entryId); }
        catch (SQLException e) { throw translate(e); }
    }

    static void validate(List<Line> lines) {
        if (lines == null || lines.size() < 2) throw new LedgerException(LedgerException.Kind.INVALID, "lancamento exige ao menos duas linhas");
        if (lines.size() > MAX_LINES) throw new LedgerException(LedgerException.Kind.INVALID, "lancamento aceita no maximo " + MAX_LINES + " linhas");
        if (lines.stream().map(Line::accountId).distinct().count() < 2) throw new LedgerException(LedgerException.Kind.INVALID, "lancamento exige ao menos duas contas diferentes");
        if (lines.stream().noneMatch(l -> l.side() == Side.D) || lines.stream().noneMatch(l -> l.side() == Side.C)) throw new LedgerException(LedgerException.Kind.INVALID, "lancamento exige ao menos um debito e um credito");
        Money d = Money.ZERO, cr = Money.ZERO;
        for (Line l : lines) {
            if (l.amount() == null || !l.amount().isPositive()) throw new LedgerException(LedgerException.Kind.INVALID, "valor da linha deve ser positivo");
            if (l.side() == Side.D) d = d.plus(l.amount()); else cr = cr.plus(l.amount());
        }
        if (d.compareTo(cr) != 0) throw new LedgerException(LedgerException.Kind.UNBALANCED, "debitos (" + d + ") diferentes de creditos (" + cr + ")");
    }

    private static Long findByKey(Connection c, long org, String key) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT id FROM journal_entries WHERE organization_id=? AND idempotency_key=?")) {
            ps.setLong(1, org); ps.setString(2, key);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getLong(1) : null; }
        }
    }

    private static long insertEntry(Connection c, long org, String key, LocalDate date, String desc, String ref, Long reversalOf) throws SQLException {
        String sql = "INSERT INTO journal_entries(organization_id, posted_on, description, external_ref, reversal_of_id, idempotency_key) VALUES (?,?,?,?,?,?) RETURNING id";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, org); ps.setDate(2, Date.valueOf(date)); ps.setString(3, desc); ps.setString(4, ref);
            if (reversalOf == null) ps.setNull(5, java.sql.Types.BIGINT); else ps.setLong(5, reversalOf);
            ps.setString(6, key);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getLong(1); }
        }
    }

    private static void insertLines(Connection c, long org, long entryId, List<Line> lines) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO journal_lines(organization_id, entry_id, account_id, side, amount) VALUES (?,?,?,?,?)")) {
            for (Line l : lines) {
                ps.setLong(1, org); ps.setLong(2, entryId); ps.setLong(3, l.accountId());
                ps.setString(4, l.side().name()); ps.setBigDecimal(5, l.amount().value());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static List<Line> loadLines(Connection c, long org, long entryId) throws SQLException {
        List<Line> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT account_id, side, amount FROM journal_lines WHERE organization_id=? AND entry_id=? ORDER BY id")) {
            ps.setLong(1, org); ps.setLong(2, entryId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new Line(rs.getLong(1), Side.valueOf(rs.getString(2)), Money.of(rs.getBigDecimal(3))));
            }
        }
        return out;
    }

    private static String firstLine(String m) {
        if (m == null) return "";
        int i = m.indexOf('\n');
        String l = (i < 0 ? m : m.substring(0, i)).replace("ERROR:", "").trim();
        return l.length() > 120 ? l.substring(0, 120) : l;
    }

    static LedgerException translate(SQLException e) {
        String state = e.getSQLState();
        if ("P0002".equals(state)) return new LedgerException(LedgerException.Kind.UNBALANCED, "lancamento desbalanceado");
        if ("P0003".equals(state)) return new LedgerException(LedgerException.Kind.INVALID, "conta inativa: novos lancamentos nao sao permitidos");
        if ("P0004".equals(state)) return new LedgerException(LedgerException.Kind.INVALID, "estorno invalido: " + firstLine(e.getMessage()));
        if ("23514".equals(state)) return new LedgerException(LedgerException.Kind.INVALID, "valor ou data fora do intervalo permitido");
        if ("23503".equals(state)) return new LedgerException(LedgerException.Kind.NOT_FOUND, "conta ou lancamento de outra organizacao ou inexistente");
        return new LedgerException(LedgerException.Kind.INVALID, "erro de persistencia (" + state + ")");
    }
}
