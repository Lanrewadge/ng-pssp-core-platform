package ng.pssp.mockbank.callback;

import java.time.OffsetDateTime;
import java.util.UUID;

// DebitNotification in contracts/openapi/mockbank.v1.yaml; duplicates carry the same notification_id
public record DebitNotification(UUID notificationId, String bankId, String externalReference, String bankReference, String status,
                                String declineCode, long amountMinor, String currency, OffsetDateTime processedAt) {
}
