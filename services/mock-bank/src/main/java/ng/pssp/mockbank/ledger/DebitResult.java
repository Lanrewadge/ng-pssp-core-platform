package ng.pssp.mockbank.ledger;

import java.time.OffsetDateTime;

public record DebitResult(String externalReference, String bankReference, String status, String declineCode,
                          long amountMinor, String currency, OffsetDateTime processedAt) {
}
