package dev.oenzoalmeida.ledgerflow.web;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** Formatacao brasileira de datas e horarios (dd/MM/aaaa e HH:mm, fuso de Sao Paulo). */
public final class Fmt {
    private Fmt() {}
    public static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    public static String date(LocalDate d) { return d == null ? "" : String.format("%02d/%02d/%d", d.getDayOfMonth(), d.getMonthValue(), d.getYear()); }
    public static String dateTime(OffsetDateTime t) {
        if (t == null) return "";
        var l = t.atZoneSameInstant(ZONE).toLocalDateTime();
        return String.format("%02d/%02d/%d %02d:%02d", l.getDayOfMonth(), l.getMonthValue(), l.getYear(), l.getHour(), l.getMinute());
    }

    private static final java.util.regex.Pattern BR = java.util.regex.Pattern.compile("(\\d{1,2})/(\\d{1,2})/(\\d{4})");
    /** Aceita dd/MM/aaaa (padrao da tela) e aaaa-MM-dd (links e API). Lanca DateTimeException se invalida. */
    public static LocalDate parse(String s) {
        String t = s.trim();
        var m = BR.matcher(t);
        if (m.matches()) return LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
        return LocalDate.parse(t);
    }
}
