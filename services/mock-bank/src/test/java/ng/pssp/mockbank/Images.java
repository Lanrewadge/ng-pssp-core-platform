package ng.pssp.mockbank;

import java.time.Duration;
import org.testcontainers.postgresql.PostgreSQLContainer;

// Same image as docker-compose.yml
final class Images {

    static final String POSTGRES = "postgres:19-alpine";

    static PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(POSTGRES).withStartupTimeout(Duration.ofMinutes(3));
    }

    private Images() {
    }
}
