package dev.oenzoalmeida.ledgerflow;

import static org.junit.jupiter.api.Assertions.*;
import dev.oenzoalmeida.ledgerflow.money.Money;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class MoneyTests {
    @Test void roundsHalfEvenToTwoDecimals() {
        assertEquals("0.12", Money.of("0.125").toString());
        assertEquals("0.14", Money.of("0.135").toString());
        assertEquals("-0.12", Money.of("-0.125").toString());
    }
    @Test void noBinaryFloatingPointDrift() {
        Money sum = Money.ZERO;
        for (int i = 0; i < 10; i++) sum = sum.plus(Money.of("0.10"));
        assertEquals(Money.of("1.00"), sum);
    }
    @Test void allocationKeepsEveryCent() {
        List<Money> parts = Money.of("100.00").allocate(3);
        assertEquals("33.34", parts.get(0).toString());
        assertEquals("33.33", parts.get(1).toString());
        Money total = parts.stream().reduce(Money.ZERO, Money::plus);
        assertEquals(Money.of("100.00"), total);
        List<Money> neg = Money.of("-0.05").allocate(2);
        assertEquals(Money.of("-0.05"), neg.stream().reduce(Money.ZERO, Money::plus));
    }
    @Test void equalityIgnoresInputScale() {
        assertEquals(Money.of(new BigDecimal("5")), Money.of("5.00"));
    }
}
