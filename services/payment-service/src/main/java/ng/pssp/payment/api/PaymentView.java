package ng.pssp.payment.api;

import java.time.OffsetDateTime;
import java.util.UUID;
import ng.pssp.payment.domain.Payment;
import ng.pssp.payment.domain.PaymentMethod;
import ng.pssp.payment.domain.PaymentStatus;

public record PaymentView(
        UUID id,
        String merchantReference,
        long amount,
        String currency,
        PaymentStatus status,
        PaymentMethod paymentMethod,
        String providerReference,
        String failureCode,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        Links links) {

    public record Links(String self, String events) {
    }

    static PaymentView from(Payment p) {
        String self = "/v1/payments/" + p.id();
        return new PaymentView(p.id(), p.merchantReference(), p.amountMinor(), p.currency(), p.status(), p.paymentMethod(),
                p.providerReference(), p.failureCode(), p.createdAt(), p.updatedAt(), new Links(self, self + "/events"));
    }
}
