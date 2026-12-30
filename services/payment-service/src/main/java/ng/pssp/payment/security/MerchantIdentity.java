package ng.pssp.payment.security;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.jwt.Jwt;

// A merchant is the Keycloak client merchant-<code>, so the token's azp names the merchant (ADR-0012)
public final class MerchantIdentity {

    private static final String PREFIX = "merchant-";
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{2,31}$");

    public static Optional<String> merchantCode(Jwt jwt) {
        String azp = jwt.getClaimAsString("azp");
        if (azp == null || !azp.startsWith(PREFIX)) {
            return Optional.empty();
        }
        String code = azp.substring(PREFIX.length()).replace('-', '_').toUpperCase(Locale.ROOT);
        return CODE.matcher(code).matches() ? Optional.of(code) : Optional.empty();
    }

    private MerchantIdentity() {
    }
}
