package dev.oenzoalmeida.ledgerflow.web;

import dev.oenzoalmeida.ledgerflow.money.Money;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Formata valores em reais no padrao pt-BR (R$ 1.234,56). Apenas apresentacao; o calculo usa Money. */
public final class Brl {
    private Brl() {}
    public static String format(Money m) {
        DecimalFormat f = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.forLanguageTag("pt-BR")));
        f.setRoundingMode(Money.ROUNDING);
        String n = f.format(m.value().abs());
        return (m.value().signum() < 0 ? "-R$\u00a0" : "R$\u00a0") + n;
    }
}
