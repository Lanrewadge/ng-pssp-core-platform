package ng.pssp.payment.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Payment(
        UUID id,
        UUID merchantId,
        String merchantCode,
        String merchantReference,
        long amountMinor,
        String currency,
        PaymentMethod paymentMethod,
        PaymentStatus status,
        String providerReference,
        String failureCode,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        int version) {

    // The payment exactly as it was first accepted, so an idempotent replay returns the original response
    public Payment asCreated() {
        return new Payment(id, merchantId, merchantCode, merchantReference, amountMinor, currency, paymentMethod,
                PaymentStatus.PENDING, null, null, createdAt, createdAt, 1);
    }
}
