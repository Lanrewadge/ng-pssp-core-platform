package ng.pssp.merchant.domain;

import java.time.OffsetDateTime;

public record StatusChange(MerchantStatus fromStatus, MerchantStatus toStatus, String reason, String changedBy, OffsetDateTime changedAt) {
}
