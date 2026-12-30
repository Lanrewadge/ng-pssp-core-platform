package ng.pssp.payment.merchant;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

// Client-credentials token of payment-service itself, cached until shortly before it expires
@Component
public class ServiceTokenProvider {

    private final RestClient http;
    private final ServiceAuthProperties props;
    private String token;
    private Instant refreshAt = Instant.EPOCH;

    public ServiceTokenProvider(RestClient.Builder builder, ServiceAuthProperties props) {
        this.http = builder.build();
        this.props = props;
    }

    public synchronized String token() {
        if (token == null || Instant.now().isAfter(refreshAt)) {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "client_credentials");
            TokenResponse r = http.post()
                    .uri(props.tokenUri())
                    .headers(h -> h.setBasicAuth(props.clientId(), props.clientSecret()))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
            if (r == null || r.accessToken() == null) {
                throw new IllegalStateException("token endpoint returned no access token");
            }
            token = r.accessToken();
            refreshAt = Instant.now().plusSeconds(Math.max(5, r.expiresIn() - 30));
        }
        return token;
    }

    public synchronized void invalidate() {
        token = null;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(@JsonProperty("access_token") String accessToken, @JsonProperty("expires_in") long expiresIn) {
    }
}
