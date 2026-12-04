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
}
