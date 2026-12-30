package ng.pssp.payment.merchant;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("pssp.service-auth")
public record ServiceAuthProperties(String tokenUri, String clientId, String clientSecret) {
}
