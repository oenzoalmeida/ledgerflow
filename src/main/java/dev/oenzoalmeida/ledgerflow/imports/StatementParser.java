package dev.oenzoalmeida.ledgerflow.imports;

import dev.oenzoalmeida.ledgerflow.money.Money;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Leitura de extratos CSV e OFX. Nao usa parser XML (sem XXE nem entidades externas): o OFX e lido
 * por varredura de texto das tags. Limites duros de tamanho, linhas e comprimento de campo.
 */
public final class StatementParser {
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    public static final int MAX_ROWS = 5000;
    private static final int MAX_FIELD = 255;

    public record Row(int line, LocalDate date, Money amount, String ref, String description) {}
    public record Error(int line, String message) {}
    public record Result(String format, List<Row> rows, List<Error> errors) {}

    private StatementParser() {}

    public static Result parse(String fileName, byte[] bytes) {
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("arquivo vazio");
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("arquivo maior que 2 MB");
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.indexOf('\uFFFD') >= 0) text = new String(bytes, StandardCharsets.ISO_8859_1);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String lower = fileName == null ? "" : fileName.toLowerCase();
        if (lower.endsWith(".ofx") || text.contains("<OFX>") || text.contains("OFXHEADER")) return parseOfx(text);
        if (lower.endsWith(".csv") || lower.endsWith(".txt") || !lower.contains(".")) return parseCsv(text);
        throw new IllegalArgumentException("formato nao suportado (use CSV ou OFX)");
    }

    // ---------------- CSV ----------------
    static Result parseCsv(String text) {
        List<List<String>> table = csvTable(text);
        List<Row> rows = new ArrayList<>(); List<Error> errors = new ArrayList<>();
        if (table.isEmpty()) throw new IllegalArgumentException("CSV sem linhas");
        List<String> header = table.get(0).stream().map(h -> norm(h)).toList();
        int iDate = idx(header, "data", "date", "dt"), iAmt = idx(header, "valor", "amount", "montante"),
            iDesc = idx(header, "descricao", "description", "historico", "memo"), iRef = idx(header, "ref", "referencia", "id", "fitid", "documento");
        if (iDate < 0 || iAmt < 0 || iDesc < 0) throw new IllegalArgumentException("cabecalho deve ter data, valor e descricao");
        for (int r = 1; r < table.size(); r++) {
            if (rows.size() + errors.size() >= MAX_ROWS) { errors.add(new Error(r + 1, "limite de " + MAX_ROWS + " linhas atingido; o restante foi ignorado")); break; }
            List<String> c = table.get(r);
            if (c.stream().allMatch(String::isBlank)) continue;
            try {
                LocalDate d = parseDate(get(c, iDate));
                Money m = parseMoney(get(c, iAmt));
                if (m.isZero()) throw new IllegalArgumentException("valor zero");
                String desc = limit(get(c, iDesc));
                if (desc.isBlank()) throw new IllegalArgumentException("descricao vazia");
                rows.add(new Row(r + 1, d, m, iRef >= 0 ? emptyToNull(limit(get(c, iRef))) : null, desc));
            } catch (IllegalArgumentException | DateTimeParseException e) {
                errors.add(new Error(r + 1, e.getMessage() == null ? "linha invalida" : e.getMessage()));
            }
        }
        return new Result("CSV", rows, errors);
    }

    static List<List<String>> csvTable(String text) {
        char delim = ',';
        String first = text.lines().findFirst().orElse("");
        if (first.chars().filter(ch -> ch == ';').count() > first.chars().filter(ch -> ch == ',').count()) delim = ';';
        List<List<String>> out = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') { if (i + 1 < text.length() && text.charAt(i + 1) == '"') { cell.append('"'); i++; } else quoted = false; }
                else cell.append(ch);
            } else if (ch == '"') quoted = true;
            else if (ch == delim) { row.add(cell.toString()); cell.setLength(0); }
            else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                row.add(cell.toString()); cell.setLength(0); out.add(row); row = new ArrayList<>();
                if (out.size() > MAX_ROWS + 5) throw new IllegalArgumentException("arquivo com linhas demais");
            } else cell.append(ch);
            if (cell.length() > 4000) throw new IllegalArgumentException("campo muito longo");
        }
        if (cell.length() > 0 || !row.isEmpty()) { row.add(cell.toString()); out.add(row); }
        return out;
    }

    // ---------------- OFX ----------------
    private static final Pattern BLOCK = Pattern.compile("<STMTTRN>(.*?)(?=<STMTTRN>|</BANKTRANLIST>|</STMTTRN>|\\z)", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    static Result parseOfx(String text) {
        List<Row> rows = new ArrayList<>(); List<Error> errors = new ArrayList<>();
        Matcher m = BLOCK.matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
            if (n > MAX_ROWS) { errors.add(new Error(n, "limite de " + MAX_ROWS + " transacoes atingido")); break; }
            String b = m.group(1);
            try {
                LocalDate d = ofxDate(tag(b, "DTPOSTED"));
                Money amt = parseMoney(tag(b, "TRNAMT"));
                if (amt.isZero()) throw new IllegalArgumentException("valor zero");
                String memo = tag(b, "MEMO"); if (memo.isBlank()) memo = tag(b, "NAME");
                if (memo.isBlank()) throw new IllegalArgumentException("sem descricao");
                rows.add(new Row(n, d, amt, emptyToNull(limit(tag(b, "FITID"))), limit(memo)));
            } catch (IllegalArgumentException | DateTimeParseException e) {
                errors.add(new Error(n, e.getMessage() == null ? "transacao invalida" : e.getMessage()));
            }
        }
        if (n == 0) throw new IllegalArgumentException("nenhuma transacao OFX encontrada");
        return new Result("OFX", rows, errors);
    }

    private static String tag(String block, String name) {
        Matcher m = Pattern.compile("<" + name + ">([^<\\r\\n]*)", Pattern.CASE_INSENSITIVE).matcher(block);
        return m.find() ? m.group(1).trim() : "";
    }
    private static LocalDate ofxDate(String s) {
        if (s.length() < 8) throw new IllegalArgumentException("data invalida");
        return LocalDate.parse(s.substring(0, 8), DateTimeFormatter.BASIC_ISO_DATE);
    }

    // ---------------- helpers ----------------
    static LocalDate parseDate(String s) {
        String t = s.trim();
        if (t.matches("\\d{4}-\\d{2}-\\d{2}")) return LocalDate.parse(t);
        if (t.matches("\\d{2}/\\d{2}/\\d{4}")) return LocalDate.parse(t, DateTimeFormatter.ofPattern("dd/MM/uuuu"));
        throw new IllegalArgumentException("data invalida: use AAAA-MM-DD ou DD/MM/AAAA");
    }

    public static Money parseMoney(String raw) {
        String s = raw.trim().replace("R$", "").replace(" ", "").replace("\u00A0", "");
        boolean neg = false;
        if (s.startsWith("(") && s.endsWith(")")) { neg = true; s = s.substring(1, s.length() - 1); }
        if (s.startsWith("-")) { neg = !neg; s = s.substring(1); } else if (s.startsWith("+")) s = s.substring(1);
        if (s.endsWith("-")) { neg = !neg; s = s.substring(0, s.length() - 1); }
        if (s.isEmpty() || !s.matches("[0-9.,]+")) throw new IllegalArgumentException("valor invalido");
        int lastComma = s.lastIndexOf(','), lastDot = s.lastIndexOf('.');
        if (lastComma >= 0 && lastDot >= 0) {
            if (lastComma > lastDot) s = s.replace(".", "").replace(',', '.'); else s = s.replace(",", "");
        } else if (lastComma >= 0) {
            if (s.indexOf(',') != lastComma) throw new IllegalArgumentException("valor invalido");
            s = s.replace(',', '.');
        } else if (lastDot >= 0 && s.indexOf('.') != lastDot) {
            throw new IllegalArgumentException("valor ambiguo");
        }
        BigDecimal v = new BigDecimal(s);
        if (v.scale() > 2) throw new IllegalArgumentException("mais de duas casas decimais");
        return Money.of(neg ? v.negate() : v);
    }

    private static int idx(List<String> header, String... names) {
        for (String n : names) { int i = header.indexOf(n); if (i >= 0) return i; }
        return -1;
    }
    private static String norm(String h) {
        return java.text.Normalizer.normalize(h.trim().toLowerCase(), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]", "");
    }
    private static String get(List<String> c, int i) { return i < c.size() ? c.get(i) : ""; }
    private static String limit(String s) { String t = s.trim(); if (t.length() > MAX_FIELD) throw new IllegalArgumentException("campo maior que " + MAX_FIELD + " caracteres"); return t; }
    private static String emptyToNull(String s) { return s.isBlank() ? null : s; }
}
