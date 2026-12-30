package ng.pssp.payment.merchant;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("pssp.merchant-service")
public record MerchantServiceProperties(String target, Duration deadline) {
}
