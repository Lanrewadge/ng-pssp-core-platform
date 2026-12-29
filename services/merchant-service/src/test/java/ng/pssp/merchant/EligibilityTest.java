package ng.pssp.merchant;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import ng.pssp.merchant.domain.Eligibility;
import ng.pssp.merchant.domain.Eligibility.Reason;
import ng.pssp.merchant.domain.Merchant;
import ng.pssp.merchant.domain.MerchantStatus;
import ng.pssp.merchant.domain.PaymentMethod;
import org.junit.jupiter.api.Test;

class EligibilityTest {

    private static Merchant merchant(MerchantStatus status) {
        return new Merchant(UUID.randomUUID(), "SHOP_1", "Shop One Ltd", "NG", status,
                new TreeSet<>(java.util.Set.of("NGN")), new TreeSet<>(java.util.Set.of(PaymentMethod.CARD)), 10_000, "merchant-shop-1");
    }

    private static Eligibility check(Merchant m, long amount, String currency, PaymentMethod method) {
        return Eligibility.check(Optional.ofNullable(m), amount, currency, method);
    }

    @Test
    void activeMerchantWithinLimitsIsEligible() {
        Merchant m = merchant(MerchantStatus.ACTIVE);
        Eligibility e = check(m, 10_000, "NGN", PaymentMethod.CARD);
        assertThat(e.eligible()).isTrue();
        assertThat(e.reason()).isNull();
        assertThat(e.merchantId()).isEqualTo(m.id());
    }

    @Test
    void reasonsInPriorityOrder() {
        assertThat(check(null, 1, "NGN", PaymentMethod.CARD).reason()).isEqualTo(Reason.MERCHANT_NOT_FOUND);
        assertThat(check(merchant(MerchantStatus.SUSPENDED), 1, "USD", PaymentMethod.MOBILE_MONEY).reason()).isEqualTo(Reason.MERCHANT_SUSPENDED);
        assertThat(check(merchant(MerchantStatus.PENDING), 1, "NGN", PaymentMethod.CARD).reason()).isEqualTo(Reason.MERCHANT_NOT_ACTIVE);
        assertThat(check(merchant(MerchantStatus.ACTIVE), 1, "USD", PaymentMethod.MOBILE_MONEY).reason()).isEqualTo(Reason.CURRENCY_NOT_ALLOWED);
        assertThat(check(merchant(MerchantStatus.ACTIVE), 1, "NGN", PaymentMethod.MOBILE_MONEY).reason()).isEqualTo(Reason.METHOD_NOT_ALLOWED);
        assertThat(check(merchant(MerchantStatus.ACTIVE), 10_001, "NGN", PaymentMethod.CARD).reason()).isEqualTo(Reason.AMOUNT_ABOVE_LIMIT);
    }

    @Test
    void clientIdIsDerivedFromMerchantCode() {
        assertThat(Merchant.clientIdFor("DEMO_A")).isEqualTo("merchant-demo-a");
        assertThat(Merchant.clientIdFor("ACME_PAY_2")).isEqualTo("merchant-acme-pay-2");
    }
}
