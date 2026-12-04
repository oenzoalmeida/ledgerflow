package dev.oenzoalmeida.ledgerflow.web;

import java.time.LocalDate;

/** Periodo de um relatorio. Datas invalidas ou invertidas sao erro explicito (nunca ignoradas em silencio), para tela e CSV usarem o mesmo filtro. */
public record Period(LocalDate from, LocalDate to) {
    public static Period parse(String de, String ate) {
        LocalDate f = one(de, "inicial"), t = one(ate, "final");
        if (f != null && t != null && t.isBefore(f)) throw new IllegalArgumentException("a data final é anterior à data inicial");
        return new Period(f, t);
    }
    private static LocalDate one(String s, String nome) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (java.time.DateTimeException e) { throw new IllegalArgumentException("data " + nome + " inválida"); }
    }
    /** Data final efetiva: a informada ou hoje. */
    public LocalDate toOrToday() { return to == null ? LocalDate.now(Fmt.ZONE) : to; }
    public String label() {
        if (from == null && to == null) return "todo o período até hoje";
        if (from == null) return "até " + Fmt.date(to);
        if (to == null) return "de " + Fmt.date(from) + " até hoje";
        return "de " + Fmt.date(from) + " a " + Fmt.date(to);
    }
}
