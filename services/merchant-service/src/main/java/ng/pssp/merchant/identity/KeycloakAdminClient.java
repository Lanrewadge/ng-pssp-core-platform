package ng.pssp.merchant.identity;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

// Keycloak admin REST API as the merchant-service client (manage, view and query clients only); never logs tokens or secrets
@Component
public class KeycloakAdminClient {

    public record ClientRef(@JsonProperty("id") String id, @JsonProperty("clientId") String clientId, @JsonProperty("enabled") boolean enabled) {
    }

    private record TokenResponse(@JsonProperty("access_token") String accessToken, @JsonProperty("expires_in") long expiresIn) {
    }

    private record Secret(@JsonProperty("value") String value) {
    }

    private final RestClient http;
    private final KeycloakProperties props;
    private volatile String token;
    private volatile Instant tokenExpiry = Instant.EPOCH;

    public KeycloakAdminClient(RestClient.Builder builder, KeycloakProperties props) {
        this.http = builder.baseUrl(props.baseUrl()).build();
        this.props = props;
    }

    public String createMerchantClient(String clientId, String legalName, boolean enabled) {
        Map<String, Object> client = Map.ofEntries(
                Map.entry("clientId", clientId),
                Map.entry("name", legalName),
                Map.entry("enabled", enabled),
                Map.entry("publicClient", false),
                Map.entry("clientAuthenticatorType", "client-secret"),
                Map.entry("standardFlowEnabled", false),
                Map.entry("implicitFlowEnabled", false),
                Map.entry("directAccessGrantsEnabled", false),
                Map.entry("serviceAccountsEnabled", true),
                Map.entry("fullScopeAllowed", false),
                Map.entry("protocol", "openid-connect"),
                Map.entry("defaultClientScopes", props.merchantScopes()),
                Map.entry("optionalClientScopes", List.of()));
        URI location;
        try {
            location = http.post().uri("/admin/realms/{realm}/clients", props.realm())
                    .headers(h -> h.setBearerAuth(token()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(client)
                    .retrieve()
                    .toBodilessEntity()
                    .getHeaders()
                    .getLocation();
        } catch (HttpClientErrorException.Conflict e) {
            throw new ClientAlreadyExistsException();
        }
        String id = location.getPath().substring(location.getPath().lastIndexOf('/') + 1);
        try {
            return http.get().uri("/admin/realms/{realm}/clients/{id}/client-secret", props.realm(), id)
                    .headers(h -> h.setBearerAuth(token()))
                    .retrieve()
                    .body(Secret.class)
                    .value();
        } catch (RuntimeException e) {
            deleteClient(id);
            throw e;
        }
    }

    public Optional<ClientRef> findClient(String clientId) {
        ClientRef[] found = http.get().uri("/admin/realms/{realm}/clients?clientId={c}&search=false", props.realm(), clientId)
                .headers(h -> h.setBearerAuth(token()))
                .retrieve()
                .body(ClientRef[].class);
        return found == null || found.length == 0 ? Optional.empty() : Optional.of(found[0]);
    }

    public void setEnabled(ClientRef client, boolean enabled) {
        http.put().uri("/admin/realms/{realm}/clients/{id}", props.realm(), client.id())
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("clientId", client.clientId(), "enabled", enabled))
                .retrieve()
                .toBodilessEntity();
    }

    public void deleteClient(String id) {
        try {
            http.delete().uri("/admin/realms/{realm}/clients/{id}", props.realm(), id)
                    .headers(h -> h.setBearerAuth(token()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() != HttpStatus.NOT_FOUND) {
                throw e;
            }
        }
    }

    private String token() {
        if (token != null && Instant.now().isBefore(tokenExpiry)) {
            return token;
        }
        synchronized (this) {
            if (token == null || !Instant.now().isBefore(tokenExpiry)) {
                var form = new LinkedMultiValueMap<String, String>();
                form.add("grant_type", "client_credentials");
                TokenResponse t = http.post().uri("/realms/{realm}/protocol/openid-connect/token", props.realm())
                        .headers(h -> h.setBasicAuth(props.clientId(), props.clientSecret()))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form)
                        .retrieve()
                        .body(TokenResponse.class);
                token = t.accessToken();
                tokenExpiry = Instant.now().plusSeconds(Math.max(5, t.expiresIn() - 30));
            }
            return token;
        }
    }
}
