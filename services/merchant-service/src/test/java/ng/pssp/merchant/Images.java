package ng.pssp.merchant;

import java.time.Duration;
import org.testcontainers.postgresql.PostgreSQLContainer;

// Same images as docker-compose.yml
final class Images {

    static final String POSTGRES = "postgres:19-alpine";
    static final String KEYCLOAK = "quay.io/keycloak/keycloak:26.8.4";

    static PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES).withStartupTimeout(Duration.ofMinutes(3));
    }

    private Images() {
    }
}
