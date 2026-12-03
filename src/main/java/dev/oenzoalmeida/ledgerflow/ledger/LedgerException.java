package dev.oenzoalmeida.ledgerflow.ledger;

public class LedgerException extends RuntimeException {
    public enum Kind { INVALID, NOT_FOUND, ALREADY_REVERSED, UNBALANCED, DUPLICATE_MATCH }
    private final Kind kind;
    public LedgerException(Kind kind, String message) { super(message); this.kind = kind; }
    public Kind kind() { return kind; }
}
