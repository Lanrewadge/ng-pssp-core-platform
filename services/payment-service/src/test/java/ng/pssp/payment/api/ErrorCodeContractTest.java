package ng.pssp.payment.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

// Every code this service returns exists in contracts/error-codes/errors.yaml with the same status, retryable flag and message
class ErrorCodeContractTest {

    @Test
    @SuppressWarnings("unchecked")
    void errorCodesMatchTheContract() throws IOException {
        Map<String, Map<String, Object>> contract;
        try (Reader r = Files.newBufferedReader(Path.of("../../contracts/error-codes/errors.yaml"))) {
            contract = (Map<String, Map<String, Object>>) new Yaml().<Map<String, Object>>load(r).get("errors");
        }
        for (ErrorCode code : ErrorCode.values()) {
            Map<String, Object> entry = contract.get(code.name());
            assertThat(entry).as(code.name()).isNotNull();
            assertThat(entry.get("http_status")).as(code.name()).isEqualTo(code.status.value());
            assertThat(entry.get("retryable")).as(code.name()).isEqualTo(code.retryable);
            assertThat(entry.get("message")).as(code.name()).isEqualTo(code.message);
        }
    }
}
