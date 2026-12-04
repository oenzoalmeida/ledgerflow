package dev.oenzoalmeida.ledgerflow;

import static org.junit.jupiter.api.Assertions.*;
import dev.oenzoalmeida.ledgerflow.reporting.CsvSafe;
import org.junit.jupiter.api.Test;

class CsvSafeTests {
    @Test void neutralizesFormulaPrefixes() {
        for (String p : new String[]{"=1+1", "+1", "-1", "@SUM(A1)", "\tx", "\rx"})
            assertTrue(CsvSafe.cell(p).startsWith("'") || CsvSafe.cell(p).startsWith("\"'"), p);
    }
    @Test void escapesQuotesAndSeparators() {
        assertEquals("\"a,b\"", CsvSafe.cell("a,b"));
        assertEquals("\"diz \"\"oi\"\"\"", CsvSafe.cell("diz \"oi\""));
        assertEquals("", CsvSafe.cell(null));
        assertEquals("plain", CsvSafe.cell("plain"));
    }
    @Test void rowJoinsCells() { assertEquals("a,'=x,c", CsvSafe.row("a", "=x", "c")); }
}
