package ng.pssp.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import ng.pssp.payment.api.CreatePaymentRequest;
import ng.pssp.payment.domain.Hashing;
import ng.pssp.payment.domain.PaymentMethod;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

class RequestHashingTest {

    private static final JsonMapper JSON = JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();

    private static byte[] hash(CreatePaymentRequest r) {
        return Hashing.sha256(JSON.writeValueAsBytes(r.canonical()));
    }

    private static CreatePaymentRequest request(long amount, Map<String, String> metadata) {
        return new CreatePaymentRequest("order-1", amount, "NGN", PaymentMethod.CARD,
                new CreatePaymentRequest.Customer("cust-1", null, "NG"), null, null, metadata);
    }

    @Test
    void keyHashIsSha256() {
        assertThat(HexFormat.of().formatHex(Hashing.idempotencyKey("abc")))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void metadataOrderDoesNotChangeTheRequestHash() {
        Map<String, String> ab = new LinkedHashMap<>();
        ab.put("a", "1");
        ab.put("b", "2");
        Map<String, String> ba = new LinkedHashMap<>();
        ba.put("b", "2");
        ba.put("a", "1");
        assertThat(hash(request(100, ab))).isEqualTo(hash(request(100, ba)));
    }

    @Test
    void anyFieldChangeChangesTheRequestHash() {
        assertThat(hash(request(100, null))).isNotEqualTo(hash(request(101, null)));
        assertThat(hash(request(100, Map.of("a", "1")))).isNotEqualTo(hash(request(100, Map.of("a", "2"))));
    }
}
