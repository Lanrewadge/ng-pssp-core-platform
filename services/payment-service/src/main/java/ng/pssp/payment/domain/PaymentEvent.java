package ng.pssp.payment.domain;

import java.time.OffsetDateTime;

public record PaymentEvent(int version, String eventType, PaymentStatus previousStatus, PaymentStatus newStatus,
                           String reason, OffsetDateTime occurredAt) {
}
