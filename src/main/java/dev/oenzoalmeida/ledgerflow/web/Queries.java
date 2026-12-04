package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.money.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Consultas filtradas e paginadas das telas. Todo filtro vira parametro nomeado; nenhum texto do usuario entra no SQL. */
public class Queries {
    public record EntryRow(long id, LocalDate postedOn, String description, String ref, Money total, boolean reversal, boolean reversed) {}
    public record BankRow(long id, LocalDate bookedOn, String description, String ref, Money amount, boolean matched) {}
    public record AccountRow(long id, String code, String name, String type, boolean bank, Money balance, long lines, boolean active) {}
    public record Paged<T>(List<T> rows, int page, int size, long total) {
        public int pages() { return (int) Math.max(1, (total + size - 1) / size); }
    }
    private final JdbcClient jdbc;
    public Queries(JdbcClient jdbc) { this.jdbc = jdbc; }

    /** Escapa curingas do LIKE para o texto digitado ser literal. */
    static String like(String q) {
        return "%" + q.trim().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    public Paged<EntryRow> entries(long org, String q, LocalDate from, LocalDate to, Long account, String kind, int page, int size) {
        int p = Math.max(1, page), s = Math.min(100, Math.max(1, size));
        StringBuilder w = new StringBuilder(" WHERE e.organization_id=:o");
        var params = new java.util.HashMap<String, Object>(); params.put("o", org);
        if (q != null && !q.isBlank()) { w.append(" AND (lower(e.description) LIKE :q ESCAPE '\\' OR lower(COALESCE(e.external_ref,'')) LIKE :q ESCAPE '\\')"); params.put("q", like(q)); }
        if (from != null) { w.append(" AND e.posted_on >= :from"); params.put("from", from); }
        if (to != null) { w.append(" AND e.posted_on <= :to"); params.put("to", to); }
        if (account != null) { w.append(" AND EXISTS (SELECT 1 FROM journal_lines l WHERE l.organization_id=e.organization_id AND l.entry_id=e.id AND l.account_id=:acc)"); params.put("acc", account); }
        if ("estorno".equals(kind)) w.append(" AND e.reversal_of_id IS NOT NULL");
        else if ("normal".equals(kind)) w.append(" AND e.reversal_of_id IS NULL");
        long total = bind(jdbc.sql("SELECT count(*) FROM journal_entries e" + w), params).query(Long.class).single();
        var rows = bind(jdbc.sql("SELECT e.id, e.posted_on, e.description, e.external_ref, e.reversal_of_id IS NOT NULL, "
                + "COALESCE((SELECT SUM(l.amount) FROM journal_lines l WHERE l.organization_id=e.organization_id AND l.entry_id=e.id AND l.side='D'),0), "
                + "EXISTS (SELECT 1 FROM journal_entries r WHERE r.organization_id=e.organization_id AND r.reversal_of_id=e.id) "
                + "FROM journal_entries e" + w + " ORDER BY e.posted_on DESC, e.id DESC LIMIT :lim OFFSET :off"), params)
                .param("lim", s).param("off", (p - 1) * s)
                .query((rs, n) -> new EntryRow(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getString(3), rs.getString(4), Money.of(rs.getBigDecimal(6)), rs.getBoolean(5), rs.getBoolean(7))).list();
        return new Paged<>(rows, p, s, total);
    }

    public Paged<BankRow> bank(long org, String q, LocalDate from, LocalDate to, String status, String sign, int page, int size) {
        int p = Math.max(1, page), s = Math.min(100, Math.max(1, size));
        StringBuilder w = new StringBuilder(" WHERE b.organization_id=:o");
        var params = new java.util.HashMap<String, Object>(); params.put("o", org);
        if (q != null && !q.isBlank()) { w.append(" AND (lower(b.description) LIKE :q ESCAPE '\\' OR lower(COALESCE(b.external_ref,'')) LIKE :q ESCAPE '\\')"); params.put("q", like(q)); }
        if (from != null) { w.append(" AND b.booked_on >= :from"); params.put("from", from); }
        if (to != null) { w.append(" AND b.booked_on <= :to"); params.put("to", to); }
        if ("conciliada".equals(status)) w.append(" AND EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.bank_transaction_id=b.id)");
        else if ("pendente".equals(status)) w.append(" AND NOT EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.bank_transaction_id=b.id)");
        if ("entrada".equals(sign)) w.append(" AND b.amount > 0"); else if ("saida".equals(sign)) w.append(" AND b.amount < 0");
        long total = bind(jdbc.sql("SELECT count(*) FROM bank_transactions b" + w), params).query(Long.class).single();
        var rows = bind(jdbc.sql("SELECT b.id, b.booked_on, b.description, b.external_ref, b.amount, EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.bank_transaction_id=b.id) "
                + "FROM bank_transactions b" + w + " ORDER BY b.booked_on DESC, b.id DESC LIMIT :lim OFFSET :off"), params)
                .param("lim", s).param("off", (p - 1) * s)
                .query((rs, n) -> new BankRow(rs.getLong(1), rs.getDate(2).toLocalDate(), rs.getString(3), rs.getString(4), Money.of(rs.getBigDecimal(5)), rs.getBoolean(6))).list();
        return new Paged<>(rows, p, s, total);
    }

    public List<AccountRow> accounts(long org) {
        return jdbc.sql("SELECT a.id, a.code, a.name, a.type, a.bank_account, COALESCE(SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END),0), count(l.id), a.active "
                + "FROM accounts a LEFT JOIN journal_lines l ON l.organization_id=a.organization_id AND l.account_id=a.id WHERE a.organization_id=:o "
                + "GROUP BY a.id, a.code, a.name, a.type, a.bank_account, a.active ORDER BY a.active DESC, a.code").param("o", org)
                .query((rs, n) -> new AccountRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getBoolean(5), Money.of(rs.getBigDecimal(6)), rs.getLong(7), rs.getBoolean(8))).list();
    }

    public record AuditRow(String at, String actor, String action, String entity, String details) {}
    public record Movement(LocalDate on, String description, String side, Money amount, Money running) {}

    public Paged<AuditRow> audit(long org, String actor, String action, LocalDate from, LocalDate to, int page, int size) {
        int p = Math.max(1, page), s = Math.min(100, Math.max(1, size));
        StringBuilder w = new StringBuilder(" WHERE organization_id=:o");
        var params = new java.util.HashMap<String, Object>(); params.put("o", org);
        if (actor != null && !actor.isBlank()) { w.append(" AND lower(actor) LIKE :a ESCAPE '\\'"); params.put("a", like(actor)); }
        if (action != null && !action.isBlank()) { w.append(" AND action = :ac"); params.put("ac", action.trim()); }
        if (from != null) { w.append(" AND at >= :f"); params.put("f", from.atStartOfDay(java.time.ZoneId.of("America/Sao_Paulo")).toOffsetDateTime()); }
        if (to != null) { w.append(" AND at < :t"); params.put("t", to.plusDays(1).atStartOfDay(java.time.ZoneId.of("America/Sao_Paulo")).toOffsetDateTime()); }
        long total = bind(jdbc.sql("SELECT count(*) FROM audit_log" + w), params).query(Long.class).single();
        var rows = bind(jdbc.sql("SELECT at, actor, action, entity, entity_id, details::text FROM audit_log" + w + " ORDER BY at DESC, id DESC LIMIT :lim OFFSET :off"), params)
                .param("lim", s).param("off", (p - 1) * s)
                .query((rs, n) -> new AuditRow(Fmt.dateTime(rs.getObject(1, java.time.OffsetDateTime.class)),
                        rs.getString(2), rs.getString(3), rs.getString(4) + (rs.getObject(5) == null ? "" : " #" + rs.getLong(5)), rs.getString(6))).list();
        return new Paged<>(rows, p, s, total);
    }

    public List<String> auditActions(long org) {
        return jdbc.sql("SELECT DISTINCT action FROM audit_log WHERE organization_id=:o ORDER BY 1").param("o", org).query(String.class).list();
    }

    /** Razao de uma conta: movimentos no periodo com saldo acumulado (debito positivo). Limitado a 2000 linhas. */
    public List<Movement> ledgerOf(long org, long account, LocalDate from, LocalDate to) {
        Money opening = from == null ? Money.ZERO : Money.of(jdbc.sql("SELECT COALESCE(SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END),0) FROM journal_lines l JOIN journal_entries e ON e.organization_id=l.organization_id AND e.id=l.entry_id "
                + "WHERE l.organization_id=:o AND l.account_id=:a AND e.posted_on < :f").param("o", org).param("a", account).param("f", from).query(java.math.BigDecimal.class).single());
        var raw = jdbc.sql("SELECT e.posted_on, e.description, l.side, l.amount FROM journal_lines l JOIN journal_entries e ON e.organization_id=l.organization_id AND e.id=l.entry_id "
                + "WHERE l.organization_id=:o AND l.account_id=:a AND (CAST(:f AS date) IS NULL OR e.posted_on >= :f) AND (CAST(:t AS date) IS NULL OR e.posted_on <= :t) ORDER BY e.posted_on, e.id, l.id LIMIT 2000")
                .param("o", org).param("a", account).param("f", from).param("t", to)
                .query((rs, n) -> new Object[] { rs.getDate(1).toLocalDate(), rs.getString(2), rs.getString(3), Money.of(rs.getBigDecimal(4)) }).list();
        List<Movement> out = new ArrayList<>();
        Money run = opening;
        for (Object[] r : raw) {
            Money amt = (Money) r[3];
            run = "D".equals(r[2]) ? run.plus(amt) : run.minus(amt);
            out.add(new Movement((LocalDate) r[0], (String) r[1], (String) r[2], amt, run));
        }
        return out;
    }

    public static final java.util.Set<String> TYPES = java.util.Set.of("ASSET", "LIABILITY", "EQUITY", "REVENUE", "EXPENSE");

    public long createAccount(long org, String code, String name, String type, boolean bank) {
        return jdbc.sql("INSERT INTO accounts(organization_id, code, name, type, bank_account) VALUES (:o,:c,:n,:t,:b) RETURNING id")
                .param("o", org).param("c", code).param("n", name).param("t", type).param("b", bank).query(Long.class).single();
    }

    public boolean updateAccount(long org, long id, String name, boolean bank) {
        return jdbc.sql("UPDATE accounts SET name=:n, bank_account=:b WHERE organization_id=:o AND id=:id").param("n", name).param("b", bank).param("o", org).param("id", id).update() == 1;
    }

    /**
     * Inativa ou reativa uma conta sem apagar nada. Para inativar, o saldo precisa estar zerado (senao ficaria saldo
     * "preso" em conta que nao aceita mais lancamentos). Retorna null se deu certo, ou a mensagem do motivo.
     */
    @org.springframework.transaction.annotation.Transactional
    public String setAccountActive(long org, long id, boolean active) {
        var row = jdbc.sql("SELECT active, COALESCE((SELECT SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END) FROM journal_lines l WHERE l.organization_id=a.organization_id AND l.account_id=a.id),0) "
                + "FROM accounts a WHERE a.organization_id=:o AND a.id=:id FOR UPDATE").param("o", org).param("id", id)
                .query((rs, n) -> new Object[] { rs.getBoolean(1), rs.getBigDecimal(2) }).optional();
        if (row.isEmpty()) return "NOT_FOUND";
        if ((Boolean) row.get()[0] == active) return active ? "A conta já está ativa." : "A conta já está inativa.";
        if (!active && ((java.math.BigDecimal) row.get()[1]).signum() != 0) return "Só é possível inativar contas com saldo zero. Zere o saldo com um lançamento e tente de novo.";
        jdbc.sql("UPDATE accounts SET active=:a, inactivated_at = CASE WHEN :a THEN NULL ELSE now() END WHERE organization_id=:o AND id=:id").param("a", active).param("o", org).param("id", id).update();
        return null;
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, java.util.Map<String, Object> params) {
        for (var e : params.entrySet()) spec = spec.param(e.getKey(), e.getValue());
        return spec;
    }

    /** Numeros de pagina para a paginacao: 1 ... atual-1 atual atual+1 ... ultimo; 0 marca reticencias. */
    public static List<Integer> pageWindow(int cur, int total) {
        List<Integer> out = new ArrayList<>();
        int last = 0;
        for (int i = 1; i <= total; i++) {
            if (i == 1 || i == total || Math.abs(i - cur) <= 1) {
                if (last != 0 && i - last > 1) out.add(0);
                out.add(i); last = i;
            }
        }
        return out;
    }
}
