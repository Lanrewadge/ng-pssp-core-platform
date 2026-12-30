package ng.pssp.payment;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

// Validates outbox payloads against contracts/event-schemas, with format checks on
final class EventContract {

    private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
            b -> b.schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build()));
    private static final Schema ENVELOPE = load("envelope.v1.json");
    private static final Schema STATUS_CHANGED = load("payment-status-changed.v1.json");

    static List<String> violations(JsonNode payload) {
        List<String> out = new ArrayList<>();
        ENVELOPE.validate(payload).forEach(e -> out.add("envelope: " + e.getMessage()));
        STATUS_CHANGED.validate(payload.get("data")).forEach(e -> out.add("data: " + e.getMessage()));
        return out;
    }

    private static Schema load(String file) {
        try {
            return REGISTRY.getSchema(Files.readString(Path.of("../../contracts/event-schemas", file)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private EventContract() {
    }
}
