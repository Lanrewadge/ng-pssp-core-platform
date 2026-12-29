package ng.pssp.merchant.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("pssp.security")
public record SecurityProperties(String issuer, String jwkSetUri) {

    public static final String MERCHANT_AUDIENCE = "pssp-api";
    public static final String INTERNAL_AUDIENCE = "pssp-internal";
}
