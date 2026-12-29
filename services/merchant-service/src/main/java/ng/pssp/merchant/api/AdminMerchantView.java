package ng.pssp.merchant.api;

import java.util.List;
import java.util.UUID;
import ng.pssp.merchant.domain.Merchant;
import ng.pssp.merchant.domain.MerchantStatus;
import ng.pssp.merchant.domain.PaymentMethod;

public record AdminMerchantView(UUID id, String merchantCode, String legalName, String countryCode, MerchantStatus status,
                                List<String> currencies, List<PaymentMethod> paymentMethods, long maxAmountMinor,
                                String clientId) {

    public static AdminMerchantView of(Merchant m) {
        return new AdminMerchantView(m.id(), m.merchantCode(), m.legalName(), m.countryCode(), m.status(),
                List.copyOf(m.currencies()), List.copyOf(m.paymentMethods()), m.maxAmountMinor(), m.keycloakClientId());
    }
}
