package ng.pssp.mockbank.ledger;

public record LedgerSummary(String currency, long succeededCount, long succeededAmountMinor, long declinedCount) {
}
