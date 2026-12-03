package dev.oenzoalmeida.ledgerflow.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Valor monetário em BRL. Politica unica de precisao: escala 2 e arredondamento
 * HALF_EVEN (arredondamento bancario), aplicada em toda entrada de dados. Nunca usa float ou double.
 */
public record Money(BigDecimal value) implements Comparable<Money> {
    public static final int SCALE = 2;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_EVEN;
    public static final Money ZERO = new Money(BigDecimal.ZERO);

    public Money {
        Objects.requireNonNull(value, "valor");
        value = value.setScale(SCALE, ROUNDING);
    }

    public static Money of(String text) {
        return new Money(new BigDecimal(text.trim()));
    }

    public static Money of(BigDecimal value) {
        return new Money(value);
    }

    public Money plus(Money other) {
        return new Money(value.add(other.value));
    }

    public Money minus(Money other) {
        return new Money(value.subtract(other.value));
    }

    public Money negate() {
        return new Money(value.negate());
    }

    public Money abs() {
        return new Money(value.abs());
    }

    public boolean isZero() {
        return value.signum() == 0;
    }

    public boolean isPositive() {
        return value.signum() > 0;
    }

    /** Divide em partes sem perder centavos: a soma das partes e sempre igual ao total. */
    public java.util.List<Money> allocate(int parts) {
        if (parts <= 0) throw new IllegalArgumentException("partes deve ser positivo");
        long cents = value.movePointRight(SCALE).longValueExact();
        long base = cents / parts;
        long rest = Math.abs(cents % parts);
        long step = cents < 0 ? -1 : 1;
        java.util.List<Money> out = new java.util.ArrayList<>();
        for (int i = 0; i < parts; i++) {
            long c = base + (i < rest ? step : 0);
            out.add(new Money(BigDecimal.valueOf(c, SCALE)));
        }
        return out;
    }

    @Override
    public int compareTo(Money o) {
        return value.compareTo(o.value);
    }

    @Override
    public String toString() {
        return value.toPlainString();
    }
}
