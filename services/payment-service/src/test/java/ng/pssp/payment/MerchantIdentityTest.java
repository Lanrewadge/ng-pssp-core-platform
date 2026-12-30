package ng.pssp.payment;

import static org.assertj.core.api.Assertions.assertThat;

import ng.pssp.payment.security.MerchantIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class MerchantIdentityTest {

    private static Jwt token(String azp) {
        var b = Jwt.withTokenValue("t").header("alg", "none").subject("s");
        if (azp != null) {
            b.claim("azp", azp);
        }
        return b.build();
    }

    @Test
    void merchantClientIdMapsToMerchantCode() {
        assertThat(MerchantIdentity.merchantCode(token("merchant-demo-a"))).contains("DEMO_A");
        assertThat(MerchantIdentity.merchantCode(token("merchant-acme-pay"))).contains("ACME_PAY");
    }

    @Test
    void otherClientsAreNotMerchants() {
        assertThat(MerchantIdentity.merchantCode(token("payment-service"))).isEmpty();
        assertThat(MerchantIdentity.merchantCode(token("pssp-operator"))).isEmpty();
        assertThat(MerchantIdentity.merchantCode(token("merchant-"))).isEmpty();
        assertThat(MerchantIdentity.merchantCode(token("merchant-1bad"))).isEmpty();
        assertThat(MerchantIdentity.merchantCode(token(null))).isEmpty();
    }
}
