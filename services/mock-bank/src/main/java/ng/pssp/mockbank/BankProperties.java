package ng.pssp.mockbank;

import java.time.Duration;
import java.util.List;
import ng.pssp.mockbank.profile.BehaviourProfile;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("bank")
public record BankProperties(
        String id,
        String name,
        String referencePrefix,
        String clientId,
        String clientSecret,
        String callbackSecret,
        String adminToken,
        Callback callback,
        BehaviourProfile profile) {

    public record Callback(List<String> allowedHosts, int maxAttempts, Duration retryDelay, Duration pollInterval) {
    }
}
