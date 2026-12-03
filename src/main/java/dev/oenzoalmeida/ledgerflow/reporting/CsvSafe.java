package dev.oenzoalmeida.ledgerflow.reporting;

/** Exportacao CSV segura: neutraliza injecao de formulas em planilhas e escapa aspas e separadores. */
public final class CsvSafe {
    private CsvSafe() {}

    public static String cell(String raw) {
        if (raw == null) return "";
        String s = raw;
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        boolean quote = s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0 || s.indexOf(';') >= 0;
        if (quote) s = "\"" + s.replace("\"", "\"\"") + "\"";
        return s;
    }

    public static String row(String... cells) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.length; i++) { if (i > 0) sb.append(','); sb.append(cell(cells[i])); }
        return sb.toString();
    }
}
