package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.money.Money;
import dev.oenzoalmeida.ledgerflow.reconciliation.ReconciliationService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Indicadores do painel. Tudo sai de consultas ao banco da organizacao; nada e fixo no codigo. */
public class DashboardService {
    public record Kpis(long bankTx, long entries, Money bankBalance, Money inflow, Money outflow, long matched, long pending,
                       Integer divergences, Integer autoSuggestions, Integer ambiguous, double rate, LocalDate firstDay, LocalDate lastDay) {}
    public record MonthRow(String label, BigDecimal in, BigDecimal out) {}
    public record DayRow(String label, BigDecimal balance) {}

    private static final int DIVERGENCE_CAP = 20_000;
    private final JdbcClient jdbc;
    private final ReconciliationService rec;
    public DashboardService(JdbcClient jdbc, ReconciliationService rec) { this.jdbc = jdbc; this.rec = rec; }

    public Kpis kpis(long org) {
        var r = jdbc.sql("SELECT count(*), COALESCE(SUM(amount) FILTER (WHERE amount>0),0), COALESCE(-SUM(amount) FILTER (WHERE amount<0),0), min(booked_on), max(booked_on) FROM bank_transactions WHERE organization_id=:o")
                .param("o", org).query((rs, n) -> new Object[] { rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3), rs.getDate(4), rs.getDate(5) }).single();
        long bankTx = (Long) r[0];
        long entries = jdbc.sql("SELECT count(*) FROM journal_entries WHERE organization_id=:o").param("o", org).query(Long.class).single();
        BigDecimal bal = jdbc.sql("SELECT COALESCE(SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END),0) FROM journal_lines l JOIN accounts a ON a.organization_id=l.organization_id AND a.id=l.account_id WHERE l.organization_id=:o AND a.bank_account")
                .param("o", org).query(BigDecimal.class).single();
        long matched = jdbc.sql("SELECT count(*) FROM reconciliation_matches WHERE organization_id=:o").param("o", org).query(Long.class).single();
        long pending = Math.max(0, bankTx - matched);
        Integer div = null, auto = null, amb = null;
        if (pending <= DIVERGENCE_CAP) {
            var ov = rec.overview(org);
            Set<Long> sugg = new HashSet<>();
            ov.auto().forEach(s -> sugg.add(s.bank().id())); ov.ambiguous().forEach(s -> sugg.add(s.bank().id()));
            Set<Long> ambIds = new HashSet<>(); ov.ambiguous().forEach(s -> ambIds.add(s.bank().id()));
            auto = ov.auto().size(); amb = ambIds.size();
            div = (int) ov.bankUnmatched().stream().filter(b -> !sugg.contains(b.id())).count();
        }
        double rate = bankTx == 0 ? 0 : (double) matched / bankTx;
        return new Kpis(bankTx, entries, Money.of(bal), Money.of((BigDecimal) r[1]), Money.of((BigDecimal) r[2]), matched, pending, div, auto, amb, rate,
                r[3] == null ? null : ((java.sql.Date) r[3]).toLocalDate(), r[4] == null ? null : ((java.sql.Date) r[4]).toLocalDate());
    }

    public List<MonthRow> months(long org, int max) {
        var rows = jdbc.sql("SELECT date_trunc('month', booked_on)::date, COALESCE(SUM(amount) FILTER (WHERE amount>0),0), COALESCE(-SUM(amount) FILTER (WHERE amount<0),0) FROM bank_transactions WHERE organization_id=:o GROUP BY 1 ORDER BY 1 DESC LIMIT :n")
                .param("o", org).param("n", max)
                .query((rs, n) -> new Object[] { rs.getDate(1).toLocalDate(), rs.getBigDecimal(2), rs.getBigDecimal(3) }).list();
        List<MonthRow> out = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) {
            LocalDate d = (LocalDate) rows.get(i)[0];
            out.add(new MonthRow(d.getMonth().getDisplayName(TextStyle.SHORT, Locale.forLanguageTag("pt-BR")).replace(".", "") + "/" + String.format("%02d", d.getYear() % 100), (BigDecimal) rows.get(i)[1], (BigDecimal) rows.get(i)[2]));
        }
        return out;
    }

    /** Saldo acumulado do extrato por dia, ultimos {@code max} dias com movimento. */
    public List<DayRow> balanceSeries(long org, int max) {
        var rows = jdbc.sql("SELECT d, SUM(s) OVER (ORDER BY d) FROM (SELECT booked_on d, SUM(amount) s FROM bank_transactions WHERE organization_id=:o GROUP BY booked_on) t ORDER BY d DESC LIMIT :n")
                .param("o", org).param("n", max).query((rs, n) -> new Object[] { rs.getDate(1).toLocalDate(), rs.getBigDecimal(2) }).list();
        List<DayRow> out = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) {
            LocalDate d = (LocalDate) rows.get(i)[0];
            out.add(new DayRow(String.format("%02d/%02d", d.getDayOfMonth(), d.getMonthValue()), (BigDecimal) rows.get(i)[1]));
        }
        return out;
    }
}
