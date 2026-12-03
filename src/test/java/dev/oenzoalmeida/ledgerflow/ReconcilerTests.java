package dev.oenzoalmeida.ledgerflow;

import static org.junit.jupiter.api.Assertions.*;
import dev.oenzoalmeida.ledgerflow.money.Money;
import dev.oenzoalmeida.ledgerflow.reconciliation.Reconciler;
import dev.oenzoalmeida.ledgerflow.reconciliation.Reconciler.*;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReconcilerTests {
    static final LocalDate D = LocalDate.of(2026, 3, 10);
    static Item it(long id, String amt, int dayOffset, String ref, String desc) {
        return new Item(id, Money.of(amt), D.plusDays(dayOffset), ref, desc);
    }

    @Test void exactMatchWithSameReferenceIsAutomatic() {
        Result r = Reconciler.run(List.of(it(1, "100.00", 0, "R1", "Pagamento fornecedor Alfa")),
                List.of(it(10, "100.00", 0, "R1", "Pagamento fornecedor Alfa")), Config.defaults());
        assertEquals(1, r.auto().size());
        assertEquals(10, r.auto().get(0).entryId());
    }
    @Test void twoEquallyGoodCandidatesAreAmbiguousNeverAutomatic() {
        Result r = Reconciler.run(List.of(it(1, "50.00", 0, "R1", "Mensalidade")),
                List.of(it(10, "50.00", 0, "R1", "Mensalidade"), it(11, "50.00", 0, "R1", "Mensalidade")), Config.defaults());
        assertTrue(r.auto().isEmpty());
        assertEquals(2, r.ambiguous().get(1L).size());
    }
    @Test void entryClaimedByTwoBankTransactionsLeavesBothAmbiguous() {
        Result r = Reconciler.run(List.of(it(1, "70.00", 0, "R9", "Aluguel"), it(2, "70.00", 0, "R9", "Aluguel")),
                List.of(it(10, "70.00", 0, "R9", "Aluguel")), Config.defaults());
        assertTrue(r.auto().isEmpty());
        assertEquals(2, r.ambiguous().size());
    }
    @Test void outsideDateWindowOrDifferentAmountIsUnmatched() {
        Result r = Reconciler.run(List.of(it(1, "10.00", 0, null, "x"), it(2, "20.00", 0, null, "y")),
                List.of(it(10, "10.00", 9, null, "x"), it(11, "20.01", 0, null, "y")), Config.defaults());
        assertEquals(2, r.unmatched().size());
    }
    @Test void toleranceAllowsSmallAmountDifference() {
        Config c = new Config(3, Money.of("0.05"), 0.9, 0.5, 0.05);
        Result r = Reconciler.run(List.of(it(1, "99.97", 0, "R1", "Taxa")), List.of(it(10, "100.00", 0, "R1", "Taxa")), c);
        assertEquals(1, r.auto().size());
    }
    @Test void weakMatchGoesToManualReviewNotAuto() {
        Result r = Reconciler.run(List.of(it(1, "30.00", 0, null, "abc")), List.of(it(10, "30.00", 2, null, "xyz")), Config.defaults());
        assertTrue(r.auto().isEmpty());
        assertTrue(r.ambiguous().containsKey(1L) || r.unmatched().contains(1L));
    }
    @Test void accentsAndCaseDoNotHurtTextSimilarity() {
        Result r = Reconciler.run(List.of(it(1, "12.00", 0, "R5", "CAFÉ DA MANHÃ")), List.of(it(10, "12.00", 0, "R5", "cafe da manha")), Config.defaults());
        assertEquals(1, r.auto().size());
        assertEquals(1.0, r.auto().get(0).score(), 0.0001);
    }
}
