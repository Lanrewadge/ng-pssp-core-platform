package ng.pssp.mockbank.ledger;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record DebitRequest(
        @NotNull @Pattern(regexp = "^[A-Za-z0-9_-]{8,64}$") String externalReference,
        @NotNull @Positive Long amountMinor,
        @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
        @NotNull PaymentMethod paymentMethod,
        UUID merchantId,
        @Size(max = 2000) String callbackUrl) {
}
