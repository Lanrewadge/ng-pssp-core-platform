package ng.pssp.merchant.domain;

import java.util.SortedSet;
import java.util.UUID;

public record Merchant(
        UUID id,
        String merchantCode,
        String legalName,
        String countryCode,
        MerchantStatus status,
        SortedSet<String> currencies,
        SortedSet<PaymentMethod> paymentMethods,
        long maxAmountMinor,
        String keycloakClientId) {

    public static String clientIdFor(String merchantCode) {
        return "merchant-" + merchantCode.toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
}
