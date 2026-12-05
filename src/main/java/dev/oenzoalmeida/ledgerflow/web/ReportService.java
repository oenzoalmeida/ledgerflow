package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.money.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Relatorios com convencoes simplificadas (docs/ledgerflow/convencoes-contabeis.md):
 * - saldo = debitos - creditos; contas de natureza devedora (Ativo, Despesa) mostram o saldo como esta,
 *   contas de natureza credora (Passivo, Patrimonio liquido, Receita) mostram creditos - debitos;
 * - regime: as datas dos lancamentos (competencia simplificada); sem depreciacao, provisoes, impostos ou consolidacao;
 * - estornos entram como lancamentos normais com datas proprias.
 * Todos os relatorios usam as mesmas consultas para a tela e para o CSV.
 */
public class ReportService {
    public record TrialRow(long id, String code, String name, String type, Money opening, Money debits, Money credits, Money closing) {}
    public record Line(String code, String name, Money amount) {}
    public record Income(List<Line> revenues, Money totalRevenue, List<Line> expenses, Money totalExpense, Money result) {}
    public record Section(String title, List<Line> lines, Money total) {}
    public record Balance(Section assets, Section liabilities, Section equity, Money periodResult, Money totalLiabEquity, Money difference) {}

    private final JdbcClient jdbc;
    public ReportService(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** Balancete: saldo anterior a data inicial, movimento no periodo e saldo final (debito positivo). */
    public List<TrialRow> trialBalance(long org, LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT a.id, a.code, a.name, a.type, "
                + "COALESCE(SUM(CASE WHEN CAST(:f AS date) IS NOT NULL AND e.posted_on < :f THEN CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END END),0) AS opening, "
                + "COALESCE(SUM(CASE WHEN (CAST(:f AS date) IS NULL OR e.posted_on >= :f) AND e.posted_on <= :t AND l.side='D' THEN l.amount END),0) AS deb, "
                + "COALESCE(SUM(CASE WHEN (CAST(:f AS date) IS NULL OR e.posted_on >= :f) AND e.posted_on <= :t AND l.side='C' THEN l.amount END),0) AS cre "
                + "FROM accounts a LEFT JOIN journal_lines l ON l.organization_id=a.organization_id AND l.account_id=a.id "
                + "LEFT JOIN journal_entries e ON e.organization_id=l.organization_id AND e.id=l.entry_id "
                + "WHERE a.organization_id=:o GROUP BY a.id, a.code, a.name, a.type ORDER BY a.code")
                .param("o", org).param("f", from).param("t", to)
                .query((rs, n) -> {
                    Money op = Money.of(rs.getBigDecimal(5)), d = Money.of(rs.getBigDecimal(6)), c = Money.of(rs.getBigDecimal(7));
                    return new TrialRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), op, d, c, op.plus(d).minus(c));
                }).list();
    }

    private static boolean creditNature(String type) { return !"ASSET".equals(type) && !"EXPENSE".equals(type); }

    private static Money natural(TrialRow r, boolean useMovement) {
        Money net = useMovement ? r.debits().minus(r.credits()) : r.closing();
        return creditNature(r.type()) ? Money.ZERO.minus(net) : net;
    }

    /** DRE: receitas menos despesas do periodo. Mostra so contas com movimento. */
    public Income income(long org, LocalDate from, LocalDate to) {
        var rows = trialBalance(org, from, to);
        List<Line> rev = new ArrayList<>(), exp = new ArrayList<>();
        Money tr = Money.ZERO, te = Money.ZERO;
        for (var r : rows) {
            if (r.debits().value().signum() == 0 && r.credits().value().signum() == 0) continue;
            Money v = natural(r, true);
            if ("REVENUE".equals(r.type())) { rev.add(new Line(r.code(), r.name(), v)); tr = tr.plus(v); }
            else if ("EXPENSE".equals(r.type())) { exp.add(new Line(r.code(), r.name(), v)); te = te.plus(v); }
        }
        return new Income(rev, tr, exp, te, tr.minus(te));
    }

    /**
     * Balanco: posicao em uma data (acumulada desde o inicio). O resultado acumulado (receitas - despesas) entra no
     * patrimonio liquido, entao Ativo = Passivo + Patrimonio liquido deve fechar; a diferenca e exibida para provar isso.
     */
    public Balance balance(long org, LocalDate asOf) {
        var rows = trialBalance(org, null, asOf);
        List<Line> a = new ArrayList<>(), l = new ArrayList<>(), e = new ArrayList<>();
        Money ta = Money.ZERO, tl = Money.ZERO, te = Money.ZERO, rev = Money.ZERO, exp = Money.ZERO;
        for (var r : rows) {
            Money v = natural(r, false);
            boolean zero = r.closing().value().signum() == 0;
            switch (r.type()) {
                case "ASSET" -> { if (!zero) a.add(new Line(r.code(), r.name(), v)); ta = ta.plus(v); }
                case "LIABILITY" -> { if (!zero) l.add(new Line(r.code(), r.name(), v)); tl = tl.plus(v); }
                case "EQUITY" -> { if (!zero) e.add(new Line(r.code(), r.name(), v)); te = te.plus(v); }
                case "REVENUE" -> rev = rev.plus(v);
                case "EXPENSE" -> exp = exp.plus(v);
                default -> { }
            }
        }
        Money result = rev.minus(exp);
        Money eqTotal = te.plus(result);
        Money right = tl.plus(eqTotal);
        return new Balance(new Section("Ativo", a, ta), new Section("Passivo", l, tl), new Section("Patrimônio líquido", e, eqTotal), result, right, ta.minus(right));
    }
}
