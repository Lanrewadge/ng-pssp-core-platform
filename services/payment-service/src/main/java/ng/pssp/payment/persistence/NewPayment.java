package ng.pssp.payment.persistence;

import java.util.UUID;
import ng.pssp.payment.domain.PaymentMethod;

public record NewPayment(
        UUID merchantId,
        String merchantCode,
        String merchantReference,
        long amountMinor,
        String currency,
        PaymentMethod paymentMethod,
        String customerReference,
        String customerEmail,
        String customerCountry,
        String description,
        String returnUrl,
        String metadataJson,
        byte[] idempotencyKeyHash,
        byte[] requestHash) {
}
