package dev.oenzoalmeida.ledgerflow.reconciliation;

import dev.oenzoalmeida.ledgerflow.money.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Conciliacao: casa transacoes bancarias com lancamentos. Funcao pura e deterministica.
 * Indexa os lancamentos por valor (O(|J|)), compara so candidatos do mesmo valor dentro da janela
 * de datas e pontua por referencia, data e descricao. Casos ambiguos nunca sao confirmados.
 */
public final class Reconciler {
    public record Item(long id, Money amount, LocalDate date, String ref, String description) {}
    public record Config(int windowDays, Money tolerance, double autoThreshold, double minScore, double margin) {
        public static Config defaults() { return new Config(3, Money.ZERO, 0.9, 0.5, 0.05); }
    }
    public record Pair(long bankId, long entryId, double score) {}
    public record Result(List<Pair> auto, Map<Long, List<Pair>> ambiguous, List<Long> unmatched) {}

    private Reconciler() {}

    public static Result run(List<Item> bank, List<Item> entries, Config cfg) {
        // Indice por valor absoluto em centavos. Com tolerancia, varre as chaves vizinhas.
        TreeMap<Long, List<Item>> byAmount = new TreeMap<>();
        for (Item e : entries) byAmount.computeIfAbsent(cents(e.amount().abs()), k -> new ArrayList<>()).add(e);
        long tolCents = cents(cfg.tolerance().abs());

        Map<Long, List<Pair>> candidates = new LinkedHashMap<>();
        for (Item b : bank) {
            long key = cents(b.amount().abs());
            List<Pair> list = new ArrayList<>();
            for (List<Item> bucket : byAmount.subMap(key - tolCents, true, key + tolCents, true).values()) {
                for (Item e : bucket) {
                    long days = Math.abs(ChronoUnit.DAYS.between(b.date(), e.date()));
                    if (days > cfg.windowDays()) continue;
                    double s = score(b, e, cfg);
                    if (s >= cfg.minScore()) list.add(new Pair(b.id(), e.id(), s));
                }
            }
            list.sort(Comparator.comparingDouble(Pair::score).reversed().thenComparingLong(Pair::entryId));
            candidates.put(b.id(), list);
        }

        // Melhor candidato de cada transacao; "claro" se ha um unico acima do limiar e margem sobre o segundo.
        Map<Long, Pair> clear = new LinkedHashMap<>();
        Map<Long, List<Pair>> ambiguous = new LinkedHashMap<>();
        List<Long> unmatched = new ArrayList<>();
        for (Item b : bank) {
            List<Pair> list = candidates.get(b.id());
            if (list.isEmpty()) { unmatched.add(b.id()); continue; }
            Pair best = list.get(0);
            boolean strong = best.score() >= cfg.autoThreshold();
            boolean alone = list.size() == 1 || list.get(1).score() < best.score() - cfg.margin();
            if (strong && alone) clear.put(b.id(), best); else ambiguous.put(b.id(), list);
        }
        // Um lancamento disputado por duas transacoes deixa as duas ambiguas.
        Map<Long, List<Long>> claimedBy = new HashMap<>();
        for (Pair p : clear.values()) claimedBy.computeIfAbsent(p.entryId(), k -> new ArrayList<>()).add(p.bankId());
        List<Pair> auto = new ArrayList<>();
        for (Pair p : clear.values()) {
            if (claimedBy.get(p.entryId()).size() > 1) ambiguous.put(p.bankId(), candidates.get(p.bankId()));
            else auto.add(p);
        }
        return new Result(auto, ambiguous, unmatched);
    }

    static double score(Item b, Item e, Config cfg) {
        double ref = (b.ref() != null && !b.ref().isBlank() && b.ref().equalsIgnoreCase(e.ref())) ? 1.0 : 0.0;
        long days = Math.abs(ChronoUnit.DAYS.between(b.date(), e.date()));
        double date = cfg.windowDays() == 0 ? (days == 0 ? 1.0 : 0.0) : Math.max(0.0, 1.0 - (double) days / (cfg.windowDays() + 1));
        double text = jaccard(tokens(b.description()), tokens(e.description()));
        return Math.round((0.5 * ref + 0.3 * date + 0.2 * text) * 1000.0) / 1000.0;
    }

    static Set<String> tokens(String s) {
        Set<String> out = new HashSet<>();
        if (s == null) return out;
        String n = java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        for (String t : n.split("[^a-z0-9]+")) if (t.length() > 1) out.add(t);
        return out;
    }

    static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() && b.isEmpty()) return 0.0;
        Set<String> inter = new HashSet<>(a); inter.retainAll(b);
        Set<String> union = new HashSet<>(a); union.addAll(b);
        return (double) inter.size() / union.size();
    }

    private static long cents(Money m) { return m.value().movePointRight(2).longValueExact(); }
}
