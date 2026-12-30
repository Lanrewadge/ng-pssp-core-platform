package ng.pssp.payment.api;

import java.time.OffsetDateTime;
import ng.pssp.payment.domain.PaymentEvent;
import ng.pssp.payment.domain.PaymentStatus;

public record PaymentEventView(long version, String eventType, PaymentStatus previousStatus, PaymentStatus newStatus,
                               String reason, OffsetDateTime occurredAt) {

    static PaymentEventView from(PaymentEvent e) {
        return new PaymentEventView(e.version(), e.eventType(), e.previousStatus(), e.newStatus(), e.reason(), e.occurredAt());
    }
}
