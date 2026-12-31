package ng.pssp.mockbank;

import static org.assertj.core.api.Assertions.assertThat;

import ng.pssp.mockbank.security.Signatures;
import org.junit.jupiter.api.Test;

class SignaturesTest {

    @Test
    void matchesTheRfcStyleHmacSha256Vector() {
        assertThat(Signatures.sign("key", "The quick brown fox jumps over the lazy dog"))
                .isEqualTo("v1=f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8");
    }

    @Test
    void anyChangeBreaksTheSignature() {
        String sig = Signatures.sign("secret", "1700000000", "POST", "/v1/debits", "{\"a\":1}");
        assertThat(Signatures.matches("secret", sig, "1700000000", "POST", "/v1/debits", "{\"a\":1}")).isTrue();
        assertThat(Signatures.matches("secret", sig, "1700000001", "POST", "/v1/debits", "{\"a\":1}")).isFalse();
        assertThat(Signatures.matches("secret", sig, "1700000000", "GET", "/v1/debits", "{\"a\":1}")).isFalse();
        assertThat(Signatures.matches("secret", sig, "1700000000", "POST", "/v1/debits", "{\"a\":2}")).isFalse();
        assertThat(Signatures.matches("other", sig, "1700000000", "POST", "/v1/debits", "{\"a\":1}")).isFalse();
        assertThat(Signatures.matches("", sig, "1700000000", "POST", "/v1/debits", "{\"a\":1}")).isFalse();
    }

    @Test
    void emptySecretsNeverMatch() {
        assertThat(Signatures.sameSecret("", "")).isFalse();
        assertThat(Signatures.sameSecret(null, null)).isFalse();
        assertThat(Signatures.sameSecret("token", "token")).isTrue();
    }
}
