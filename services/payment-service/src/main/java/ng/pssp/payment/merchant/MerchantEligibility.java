package ng.pssp.payment.merchant;

import java.util.UUID;

public record MerchantEligibility(boolean eligible, Reason reason, UUID merchantId) {

    public enum Reason {
        MERCHANT_NOT_FOUND, MERCHANT_SUSPENDED, MERCHANT_NOT_ACTIVE, CURRENCY_NOT_ALLOWED, METHOD_NOT_ALLOWED, AMOUNT_ABOVE_LIMIT
    }
}
