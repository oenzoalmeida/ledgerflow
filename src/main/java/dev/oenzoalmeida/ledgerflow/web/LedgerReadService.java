package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.money.Money;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;
import javax.sql.DataSource;

/** Consultas de leitura do razao, sempre filtradas por organizacao. */
public class LedgerReadService {
    public record AccountBalance(long id, String code, String name, String type, Money balance) {}
    public record EntryRow(long id, LocalDate postedOn, String description, String externalRef, Money total, boolean reversal) {}
    public record Page(List<EntryRow> rows, int page, int size, long total) {
        public int pages() { return (int) Math.max(1, (total + size - 1) / size); }
    }

    private final DataSource ds;
    public LedgerReadService(DataSource ds) { this.ds = ds; }

    public String organizationName(long org) {
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement("SELECT name FROM organizations WHERE id=?")) {
            ps.setLong(1, org);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        } catch (SQLException e) { throw new IllegalStateException(e); }
    }

    public List<AccountBalance> balances(long org) {
        String sql = "SELECT a.id, a.code, a.name, a.type, COALESCE(SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END),0) "
                + "FROM accounts a LEFT JOIN journal_lines l ON l.organization_id=a.organization_id AND l.account_id=a.id "
                + "WHERE a.organization_id=? GROUP BY a.id, a.code, a.name, a.type ORDER BY a.code";
        List<AccountBalance> out = new ArrayList<>();
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, org);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new AccountBalance(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), Money.of(rs.getBigDecimal(5))));
            }
        } catch (SQLException e) { throw new IllegalStateException(e); }
        return out;
    }

    public Page entries(long org, int page, int size) {
        int p = Math.max(1, page), s = Math.min(100, Math.max(1, size));
        long total;
        List<EntryRow> rows = new ArrayList<>();
        String sql = "SELECT e.id, e.posted_on, e.description, e.external_ref, e.reversal_of_id IS NOT NULL, "
                + "COALESCE((SELECT SUM(l.amount) FROM journal_lines l WHERE l.organization_id=e.organization_id AND l.entry_id=e.id AND l.side='D'),0) "
                + "FROM journal_entries e WHERE e.organization_id=? ORDER BY e.posted_on DESC, e.id DESC LIMIT ? OFFSET ?";
        try (Connection c = ds.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement("SELECT count(*) FROM journal_entries WHERE organization_id=?")) {
                ps.setLong(1, org);
                try (ResultSet rs = ps.executeQuery()) { rs.next(); total = rs.getLong(1); }
            }
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setLong(1, org); ps.setInt(2, s); ps.setInt(3, (p - 1) * s);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) rows.add(new EntryRow(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getString(3), rs.getString(4), Money.of(rs.getBigDecimal(6)), rs.getBoolean(5)));
                }
            }
        } catch (SQLException e) { throw new IllegalStateException(e); }
        return new Page(rows, p, s, total);
    }
}
