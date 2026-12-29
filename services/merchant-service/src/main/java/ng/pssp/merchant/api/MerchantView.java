package ng.pssp.merchant.api;

import java.util.List;
import java.util.UUID;
import ng.pssp.merchant.domain.Merchant;
import ng.pssp.merchant.domain.MerchantStatus;
import ng.pssp.merchant.domain.PaymentMethod;

// Public Merchant schema from contracts/openapi/payments.v1.yaml
public record MerchantView(UUID id, String merchantCode, String legalName, String countryCode, MerchantStatus status,
                           List<String> currencies, List<PaymentMethod> paymentMethods) {

    public static MerchantView of(Merchant m) {
        return new MerchantView(m.id(), m.merchantCode(), m.legalName(), m.countryCode(), m.status(),
                List.copyOf(m.currencies()), List.copyOf(m.paymentMethods()));
    }
}
