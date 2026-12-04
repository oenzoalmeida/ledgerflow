package dev.oenzoalmeida.ledgerflow.reconciliation;

import dev.oenzoalmeida.ledgerflow.audit.AuditService;
import dev.oenzoalmeida.ledgerflow.ledger.LedgerException;
import dev.oenzoalmeida.ledgerflow.money.Money;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Conciliacao entre transacoes bancarias e lancamentos que movimentam contas marcadas como bancarias.
 * Sinais precisam coincidir (entrada com entrada, saida com saida). Ambiguidade nunca e confirmada sozinha.
 */
public class ReconciliationService {
    public record Suggestion(Reconciler.Item bank, Reconciler.Item entry, double score) {}
    public record Overview(List<Suggestion> auto, List<Suggestion> ambiguous, List<Reconciler.Item> bankUnmatched, List<Reconciler.Item> entriesUnmatched,
                           Money bankTotal, Money entryTotal, List<Reconciler.Item> bankDivergent, List<Reconciler.Item> entryDivergent) {
        /** Transacoes bancarias pendentes que tem ao menos uma sugestao (sem ambiguidade ou em revisao). */
        public long bankWithSuggestion() { return bankUnmatched.size() - bankDivergent.size(); }
        /** Transacoes bancarias com mais de um candidato ou abaixo do limiar automatico. */
        public long bankManualReview() {
            var autoIds = new HashSet<Long>(); auto.forEach(s -> autoIds.add(s.bank().id()));
            var amb = new HashSet<Long>(); ambiguous.forEach(s -> { if (!autoIds.contains(s.bank().id())) amb.add(s.bank().id()); });
            return amb.size();
        }
        public long bankAutoReady() { var ids = new HashSet<Long>(); auto.forEach(s -> ids.add(s.bank().id())); return ids.size(); }
    }
    /**
     * Indicadores unicos de pendencia (usados no painel, na conciliacao e nas divergencias):
     * pendente = com sugestao + divergente; com sugestao = pronta para confirmar (sem ambiguidade) + em revisao manual.
     * Campos nulos = indisponivel (volume acima do limite de calculo em memoria); NUNCA zero.
     */
    public record Counts(boolean available, long bankPending, Long withSuggestion, Long autoReady, Long manualReview, Long divergent, long entryPending, Long entryDivergent, long matched, long bankTotal) {}
    public static final int OVERVIEW_CAP = 20_000;

    private final JdbcClient jdbc;
    private final MatchStore matches;
    private final AuditService audit;
    public ReconciliationService(JdbcClient jdbc, MatchStore matches, AuditService audit) { this.jdbc = jdbc; this.matches = matches; this.audit = audit; }

    public List<Reconciler.Item> unmatchedBank(long org) {
        return jdbc.sql("SELECT b.id, b.amount, b.booked_on, b.external_ref, b.description FROM bank_transactions b WHERE b.organization_id=:o "
                + "AND NOT EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.bank_transaction_id=b.id) ORDER BY b.booked_on, b.id")
                .param("o", org).query((rs, n) -> new Reconciler.Item(rs.getLong(1), Money.of(rs.getBigDecimal(2)), rs.getDate(3).toLocalDate(), rs.getString(4), rs.getString(5))).list();
    }

    /** Efeito liquido do lancamento nas contas bancarias (debito positivo). */
    public List<Reconciler.Item> unmatchedEntries(long org) {
        return jdbc.sql("SELECT e.id, SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END) AS net, e.posted_on, e.external_ref, e.description "
                + "FROM journal_entries e JOIN journal_lines l ON l.organization_id=e.organization_id AND l.entry_id=e.id "
                + "JOIN accounts a ON a.organization_id=l.organization_id AND a.id=l.account_id AND a.bank_account "
                + "WHERE e.organization_id=:o AND NOT EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.journal_entry_id=e.id) "
                + "GROUP BY e.id, e.posted_on, e.external_ref, e.description HAVING SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END) <> 0 ORDER BY e.posted_on, e.id")
                .param("o", org).query((rs, n) -> new Reconciler.Item(rs.getLong(1), Money.of(rs.getBigDecimal(2)), rs.getDate(3).toLocalDate(), rs.getString(4), rs.getString(5))).list();
    }

    public Reconciler.Config config(long org) {
        return jdbc.sql("SELECT window_days, auto_threshold, min_score, margin FROM reconciliation_settings WHERE organization_id=:o").param("o", org)
                .query((rs, n) -> new Reconciler.Config(rs.getInt(1), Money.ZERO, rs.getDouble(2), rs.getDouble(3), rs.getDouble(4))).optional().orElse(Reconciler.Config.defaults());
    }

    public void saveConfig(long org, String actor, int windowDays, double autoThreshold, double minScore, double margin) {
        if (windowDays < 0 || windowDays > 30) throw new IllegalArgumentException("janela de 0 a 30 dias");
        if (autoThreshold < 0.5 || autoThreshold > 1) throw new IllegalArgumentException("limiar automático entre 0,50 e 1,00");
        if (minScore < 0 || minScore > autoThreshold) throw new IllegalArgumentException("pontuação mínima entre 0 e o limiar automático");
        if (margin < 0 || margin > 0.5) throw new IllegalArgumentException("margem entre 0 e 0,50");
        jdbc.sql("INSERT INTO reconciliation_settings(organization_id, window_days, auto_threshold, min_score, margin) VALUES (:o,:w,:t,:m,:g) "
                + "ON CONFLICT (organization_id) DO UPDATE SET window_days=EXCLUDED.window_days, auto_threshold=EXCLUDED.auto_threshold, min_score=EXCLUDED.min_score, margin=EXCLUDED.margin, updated_at=now()")
                .param("o", org).param("w", windowDays).param("t", autoThreshold).param("m", minScore).param("g", margin).update();
        audit.record(org, actor, "CONFIG_CONCILIACAO", "reconciliation_settings", org, Map.of("janela", String.valueOf(windowDays), "limiar", String.valueOf(autoThreshold), "minimo", String.valueOf(minScore), "margem", String.valueOf(margin)));
    }

    public Overview overview(long org) {
        List<Reconciler.Item> bank = unmatchedBank(org), entries = unmatchedEntries(org);
        Map<Long, Reconciler.Item> bById = new HashMap<>(), eById = new HashMap<>();
        bank.forEach(b -> bById.put(b.id(), b)); entries.forEach(e -> eById.put(e.id(), e));
        List<Suggestion> auto = new ArrayList<>(), amb = new ArrayList<>();
        Set<Long> bankUsed = new HashSet<>(), entryUsed = new HashSet<>();
        for (boolean positive : new boolean[] { true, false }) {
            var bs = bank.stream().filter(b -> b.amount().isPositive() == positive).toList();
            var es = entries.stream().filter(e -> e.amount().isPositive() == positive).toList();
            var r = Reconciler.run(bs, es, config(org));
            for (var p : r.auto()) { auto.add(new Suggestion(bById.get(p.bankId()), eById.get(p.entryId()), p.score())); bankUsed.add(p.bankId()); entryUsed.add(p.entryId()); }
            for (var list : r.ambiguous().values()) for (var p : list) amb.add(new Suggestion(bById.get(p.bankId()), eById.get(p.entryId()), p.score()));
        }
        amb.sort(Comparator.comparingDouble(Suggestion::score).reversed());
        Money bt = bank.stream().map(Reconciler.Item::amount).reduce(Money.ZERO, Money::plus);
        Money et = entries.stream().map(Reconciler.Item::amount).reduce(Money.ZERO, Money::plus);
        Set<Long> sugB = new HashSet<>(), sugE = new HashSet<>();
        auto.forEach(x -> { sugB.add(x.bank().id()); sugE.add(x.entry().id()); });
        amb.forEach(x -> { sugB.add(x.bank().id()); sugE.add(x.entry().id()); });
        return new Overview(auto, amb, bank, entries, bt, et, bank.stream().filter(b -> !sugB.contains(b.id())).toList(), entries.stream().filter(e -> !sugE.contains(e.id())).toList());
    }

    public long bankPendingCount(long org) {
        return jdbc.sql("SELECT count(*) FROM bank_transactions b WHERE b.organization_id=:o AND NOT EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.bank_transaction_id=b.id)").param("o", org).query(Long.class).single();
    }

    public long entryPendingCount(long org) {
        return jdbc.sql("SELECT count(*) FROM (SELECT e.id FROM journal_entries e JOIN journal_lines l ON l.organization_id=e.organization_id AND l.entry_id=e.id "
                + "JOIN accounts a ON a.organization_id=l.organization_id AND a.id=l.account_id AND a.bank_account WHERE e.organization_id=:o "
                + "AND NOT EXISTS (SELECT 1 FROM reconciliation_matches m WHERE m.journal_entry_id=e.id) GROUP BY e.id HAVING SUM(CASE l.side WHEN 'D' THEN l.amount ELSE -l.amount END) <> 0) t")
                .param("o", org).query(Long.class).single();
    }

    /** Contagens coerentes entre painel, conciliacao e divergencias. Acima do limite, so os totais exatos por SQL ficam disponiveis. */
    public Counts counts(long org) {
        long bp = bankPendingCount(org), ep = entryPendingCount(org);
        long matched = matchedCount(org);
        long bankTotal = jdbc.sql("SELECT count(*) FROM bank_transactions WHERE organization_id=:o").param("o", org).query(Long.class).single();
        if (bp > OVERVIEW_CAP || ep > OVERVIEW_CAP) return new Counts(false, bp, null, null, null, null, ep, null, matched, bankTotal);
        var ov = overview(org);
        return new Counts(true, bp, ov.bankWithSuggestion(), ov.bankAutoReady(), ov.bankManualReview(), (long) ov.bankDivergent().size(), ep, (long) ov.entryDivergent().size(), matched, bankTotal);
    }

    public boolean confirmManual(long org, String actor, long bankId, long entryId) {
        Reconciler.Item b = unmatchedBank(org).stream().filter(x -> x.id() == bankId).findFirst().orElseThrow(() -> new LedgerException(LedgerException.Kind.NOT_FOUND, "transacao bancaria inexistente ou ja conciliada"));
        Reconciler.Item e = unmatchedEntries(org).stream().filter(x -> x.id() == entryId).findFirst().orElseThrow(() -> new LedgerException(LedgerException.Kind.NOT_FOUND, "lancamento inexistente ou ja conciliado"));
        if (b.amount().compareTo(e.amount()) != 0) throw new LedgerException(LedgerException.Kind.INVALID, "valores diferentes: trate como divergencia, nao como conciliacao");
        boolean ok = matches.confirm(org, bankId, entryId, "MANUAL", 1.0);
        if (ok) audit.record(org, actor, "CONCILIAR_MANUAL", "reconciliation_match", bankId, Map.of("banco", String.valueOf(bankId), "lancamento", String.valueOf(entryId)));
        return ok;
    }

    /** Confirma somente as sugestoes sem ambiguidade. */
    public int confirmAuto(long org, String actor) {
        int n = 0;
        for (Suggestion s : overview(org).auto()) {
            if (matches.confirm(org, s.bank().id(), s.entry().id(), "AUTO", s.score())) {
                n++;
                audit.record(org, actor, "CONCILIAR_AUTO", "reconciliation_match", s.bank().id(), Map.of("banco", String.valueOf(s.bank().id()), "lancamento", String.valueOf(s.entry().id())));
            }
        }
        return n;
    }

    public long matchedCount(long org) {
        return jdbc.sql("SELECT count(*) FROM reconciliation_matches WHERE organization_id=:o").param("o", org).query(Long.class).single();
    }
}
