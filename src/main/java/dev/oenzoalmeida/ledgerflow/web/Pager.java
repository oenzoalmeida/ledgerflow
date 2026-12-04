package dev.oenzoalmeida.ledgerflow.web;

import java.util.List;

/** Paginacao em memoria para listas calculadas (sugestoes, divergencias). {@code base} ja traz os outros filtros; {@code param} e o nome do parametro da pagina. */
public record Pager<T>(List<T> rows, int page, int pages, long total, int size, String base, String param) {
    public static <T> Pager<T> of(List<T> all, int page, int size, String base, String param) {
        int pages = (int) Math.max(1, (all.size() + size - 1L) / size);
        int p = Math.min(Math.max(1, page), pages);
        int from = Math.min(all.size(), (p - 1) * size);
        return new Pager<>(all.subList(from, Math.min(all.size(), from + size)), p, pages, all.size(), size, base, param);
    }
    public String url(int n) { return base + (base.contains("?") ? "&" : "?") + param + "=" + n; }
    public List<Integer> window() { return Queries.pageWindow(page, pages); }
    public int first() { return total == 0 ? 0 : (page - 1) * size + 1; }
    public int last() { return (int) Math.min(total, (long) page * size); }
}
