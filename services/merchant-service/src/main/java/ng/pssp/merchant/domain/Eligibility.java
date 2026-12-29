package ng.pssp.merchant.domain;

import java.util.Optional;
import java.util.UUID;

public record Eligibility(boolean eligible, Reason reason, UUID merchantId) {

    public enum Reason {
        MERCHANT_NOT_FOUND,
        MERCHANT_SUSPENDED,
        MERCHANT_NOT_ACTIVE,
        CURRENCY_NOT_ALLOWED,
        METHOD_NOT_ALLOWED,
        AMOUNT_ABOVE_LIMIT
    }

    public static Eligibility check(Optional<Merchant> found, long amountMinor, String currency, PaymentMethod method) {
        if (found.isEmpty()) {
            return new Eligibility(false, Reason.MERCHANT_NOT_FOUND, null);
        }
        Merchant m = found.get();
        Reason reason = switch (m.status()) {
            case SUSPENDED -> Reason.MERCHANT_SUSPENDED;
            case PENDING -> Reason.MERCHANT_NOT_ACTIVE;
            case ACTIVE -> !m.currencies().contains(currency) ? Reason.CURRENCY_NOT_ALLOWED
                    : !m.paymentMethods().contains(method) ? Reason.METHOD_NOT_ALLOWED
                    : amountMinor > m.maxAmountMinor() ? Reason.AMOUNT_ABOVE_LIMIT
                    : null;
        };
        return new Eligibility(reason == null, reason, m.id());
    }
}
