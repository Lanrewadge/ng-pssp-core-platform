package ng.pssp.payment;

import static org.assertj.core.api.Assertions.assertThat;

import io.grpc.Grpc;
import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// End to end against real Postgres and Keycloak; merchant-service is replaced by a gRPC stub with the same auth rule
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PaymentFlowIT {

    private static final String PAYMENT_SECRET = "payment-service-test-only";
    private static final String OPERATOR_SECRET = "pssp-operator-test-only";
    private static final String DEMO_A_SECRET = "merchant-demo-a-test-only";
    private static final String DEMO_B_SECRET = "merchant-demo-b-test-only";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer PG = Images.postgres();

    @Container
    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>(Images.KEYCLOAK)
            .withCommand("start-dev", "--import-realm", "--health-enabled=true")
            .withEnv("MERCHANT_DEMO_A_SECRET", DEMO_A_SECRET)
            .withEnv("MERCHANT_DEMO_B_SECRET", DEMO_B_SECRET)
            .withEnv("MERCHANT_SERVICE_CLIENT_SECRET", "merchant-service-test-only")
            .withEnv("PSSP_OPERATOR_SECRET", OPERATOR_SECRET)
            .withEnv("PAYMENT_SERVICE_SECRET", PAYMENT_SECRET)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../../infrastructure/local/keycloak/realm-pssp.json")),
                    "/opt/keycloak/data/import/realm-pssp.json")
            .withExposedPorts(8080, 9000)
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).withStartupTimeout(Duration.ofMinutes(8)));

    static final FakeMerchantService MERCHANTS = new FakeMerchantService();
    static final Server MERCHANT_GRPC = startMerchantStub();

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcClient jdbc;

    static Server startMerchantStub() {
        try {
            return Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create())
                    .addService(ServerInterceptors.intercept(MERCHANTS, MERCHANTS.auth))
                    .build()
                    .start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @AfterAll
    static void stopMerchantStub() throws InterruptedException {
        MERCHANT_GRPC.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("pssp.security.issuer", () -> keycloakUrl() + "/realms/pssp");
        r.add("pssp.service-auth.token-uri", () -> keycloakUrl() + "/realms/pssp/protocol/openid-connect/token");
        r.add("pssp.service-auth.client-secret", () -> PAYMENT_SECRET);
        r.add("pssp.merchant-service.target", () -> "localhost:" + MERCHANT_GRPC.getPort());
    }

    static String keycloakUrl() {
        return "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
    }

    static String accessToken(String clientId, String secret) throws Exception {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(keycloakUrl() + "/realms/pssp/protocol/openid-connect/token"))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as("token for %s", clientId).isEqualTo(200);
        return JSON.readTree(r.body()).get("access_token").asString();
    }

    HttpResponse<String> call(String method, String path, String bearer, String idempotencyKey, String correlationId, String body)
            throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        if (idempotencyKey != null) {
            b.header("Idempotency-Key", idempotencyKey);
        }
        if (correlationId != null) {
            b.header("X-Correlation-ID", correlationId);
        }
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> create(String bearer, String key, String body) throws Exception {
        return call("POST", "/v1/payments", bearer, key, null, body);
    }

    static String payment(String reference, long amount, String currency, String method) {
        return """
                {"merchant_reference":"%s","amount":%d,"currency":"%s","payment_method":"%s",
                 "customer":{"reference":"cust-77","email":"buyer@example.com","country":"NG"},
                 "description":"Order","return_url":"https://shop.example/return","metadata":{"b":"2","a":"1"}}
                """.formatted(reference, amount, currency, method);
    }

    static String key() {
        return "key-" + UUID.randomUUID();
    }

    static String errorCode(HttpResponse<String> r) {
        return JSON.readTree(r.body()).at("/error/code").asString();
    }

    long paymentsWithReference(String reference) {
        return jdbc.sql("SELECT count(*) FROM payments WHERE merchant_reference = ?").param(reference).query(Long.class).single();
    }

    List<JsonNode> outbox(String paymentId) {
        return jdbc.sql("SELECT payload::text FROM outbox WHERE aggregate_id = ?::uuid ORDER BY id").param(paymentId)
                .query(String.class).list().stream().map(JSON::readTree).toList();
    }

    @Test
    void sameKeySameRequestReplaysAndDifferentRequestConflicts() throws Exception {
        String token = accessToken("merchant-demo-a", DEMO_A_SECRET);
        String key = key();
        String correlation = UUID.randomUUID().toString();
        var created = call("POST", "/v1/payments", token, key, correlation, payment("order-replay", 150000, "NGN", "CARD"));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(202);
        assertThat(created.headers().firstValue("X-Correlation-ID")).contains(correlation);
        JsonNode body = JSON.readTree(created.body());
        String id = body.get("id").asString();
        assertThat(created.headers().firstValue("Location")).contains("/v1/payments/" + id);
        assertThat(body.get("status").asString()).isEqualTo("PENDING");
        assertThat(body.get("amount").asLong()).isEqualTo(150000);
        assertThat(body.at("/links/events").asString()).isEqualTo("/v1/payments/" + id + "/events");
        assertThat(body.has("customer")).isFalse();

        // Same request with fields and metadata in another order
        var replay = create(token, key, """
                {"currency":"NGN","amount":150000,"merchant_reference":"order-replay","payment_method":"CARD",
                 "metadata":{"a":"1","b":"2"},"return_url":"https://shop.example/return","description":"Order",
                 "customer":{"country":"NG","email":"buyer@example.com","reference":"cust-77"}}
                """);
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(replay.headers().firstValue("Idempotent-Replayed")).contains("true");
        assertThat(JSON.readTree(replay.body())).isEqualTo(body);

        var conflict = create(token, key, payment("order-replay", 150001, "NGN", "CARD"));
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(errorCode(conflict)).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(JSON.readTree(conflict.body()).at("/error/retryable").asBoolean()).isFalse();

        assertThat(paymentsWithReference("order-replay")).isEqualTo(1);
        assertThat(MERCHANTS.callers).contains("payment-service");
        List<JsonNode> messages = outbox(id);
        assertThat(messages).hasSize(1);
        assertThat(EventContract.violations(messages.getFirst())).isEmpty();
        assertThat(messages.getFirst().get("correlation_id").asString()).isEqualTo(correlation);
    }

    @Test
    void tenDuplicatesFiveInParallelCreateOnePayment() throws Exception {
        String token = accessToken("merchant-demo-a", DEMO_A_SECRET);
        String key = key();
        String body = payment("order-burst", 990000, "NGN", "BANK_TRANSFER");
        List<HttpResponse<String>> responses = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<HttpResponse<String>>> parallel = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                parallel.add(() -> create(token, key, body));
            }
            for (Future<HttpResponse<String>> f : pool.invokeAll(parallel)) {
                responses.add(f.get());
            }
        }
        for (int i = 0; i < 5; i++) {
            responses.add(create(token, key, body));
        }
        assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(200, 202);
        assertThat(responses).filteredOn(r -> r.statusCode() == 202).hasSize(1);
        assertThat(responses.stream().map(r -> JSON.readTree(r.body()).get("id").asString()).distinct()).hasSize(1);
        assertThat(paymentsWithReference("order-burst")).isEqualTo(1);
        String id = JSON.readTree(responses.getFirst().body()).get("id").asString();
        assertThat(outbox(id)).hasSize(1);
    }

    @Test
    void invalidOrIneligibleRequestsCreateNothing() throws Exception {
        String token = accessToken("merchant-demo-a", DEMO_A_SECRET);
        long before = jdbc.sql("SELECT count(*) FROM payments").query(Long.class).single();
        String valid = payment("order-bad", 1000, "NGN", "CARD");

        record Case(String key, String body, int status, String code) {
        }
        List<Case> cases = List.of(
                new Case(null, valid, 400, "IDEMPOTENCY_KEY_REQUIRED"),
                new Case("short", valid, 400, "INVALID_REQUEST"),
                new Case(key(), valid.replace("\"description\"", "\"unexpected\":1,\"description\""), 400, "INVALID_REQUEST"),
                new Case(key(), payment("order-bad", 1000, "NGN", "CARD").replace("\"amount\":1000", "\"amount\":10.5"), 400, "INVALID_REQUEST"),
                new Case(key(), payment("order-bad", 0, "NGN", "CARD"), 400, "INVALID_REQUEST"),
                new Case(key(), payment("order-bad", 1000, "NGN", "CHEQUE"), 400, "INVALID_REQUEST"),
                new Case(key(), valid.replace("https://shop.example/return", "javascript:alert(1)"), 400, "INVALID_REQUEST"),
                new Case(key(), valid.replace("\"reference\":\"cust-77\"", "\"reference\":\"\""), 400, "INVALID_REQUEST"),
                new Case(key(), payment("order-bad", 1000, "XYZ", "CARD"), 422, "UNSUPPORTED_CURRENCY"),
                new Case(key(), payment("order-bad", 1000, "GHS", "CARD"), 422, "UNSUPPORTED_CURRENCY"),
                new Case(key(), payment("order-bad", 1000, "NGN", "MOBILE_MONEY"), 422, "PAYMENT_METHOD_NOT_ALLOWED"),
                new Case(key(), payment("order-bad", 500_000_001L, "NGN", "CARD"), 422, "AMOUNT_ABOVE_LIMIT"));
        for (Case c : cases) {
            var r = create(token, c.key(), c.body());
            assertThat(r.statusCode()).as("%s -> %s", c.code(), r.body()).isEqualTo(c.status());
            assertThat(errorCode(r)).isEqualTo(c.code());
        }
        assertThat(jdbc.sql("SELECT count(*) FROM payments").query(Long.class).single()).isEqualTo(before);
    }

    @Test
    void onlyTheOwningActiveMerchantCanUseAPayment() throws Exception {
        String demoA = accessToken("merchant-demo-a", DEMO_A_SECRET);
        String demoB = accessToken("merchant-demo-b", DEMO_B_SECRET);
        String id = JSON.readTree(create(demoA, key(), payment("order-owned", 5000, "USD", "CARD")).body()).get("id").asString();

        assertThat(call("GET", "/v1/payments/" + id, null, null, null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/v1/payments/" + id, accessToken("payment-service", PAYMENT_SECRET), null, null, null).statusCode())
                .as("internal audience is not accepted").isEqualTo(401);
        assertThat(call("GET", "/v1/payments/" + id, accessToken("pssp-operator", OPERATOR_SECRET), null, null, null).statusCode())
                .isEqualTo(401);

        assertThat(call("GET", "/v1/payments/" + id, demoB, null, null, null).statusCode()).isEqualTo(404);
        assertThat(call("GET", "/v1/payments/" + id + "/events", demoB, null, null, null).statusCode()).isEqualTo(404);
        assertThat(call("POST", "/v1/payments/" + id + "/cancel", demoB, key(), null, null).statusCode()).isEqualTo(404);
        assertThat(call("GET", "/v1/payments/" + UUID.randomUUID(), demoA, null, null, null).statusCode()).isEqualTo(404);
        assertThat(call("GET", "/v1/payments/not-a-uuid", demoA, null, null, null).statusCode()).isEqualTo(400);
        assertThat(call("GET", "/v1/payments/" + id, demoA, null, null, null).statusCode()).isEqualTo(200);

        var suspended = create(demoB, key(), payment("order-b", 5000, "GHS", "MOBILE_MONEY"));
        assertThat(suspended.statusCode()).isEqualTo(403);
        assertThat(errorCode(suspended)).isEqualTo("MERCHANT_SUSPENDED");
    }

    @Test
    void cancelWorksOnlyBeforeSubmissionAndIsRecorded() throws Exception {
        String token = accessToken("merchant-demo-a", DEMO_A_SECRET);
        String id = JSON.readTree(create(token, key(), payment("order-cancel", 7000, "NGN", "CARD")).body()).get("id").asString();

        var noKey = call("POST", "/v1/payments/" + id + "/cancel", token, null, null, null);
        assertThat(noKey.statusCode()).isEqualTo(400);
        assertThat(errorCode(noKey)).isEqualTo("IDEMPOTENCY_KEY_REQUIRED");
        for (int i = 0; i < 2; i++) {
            var cancelled = call("POST", "/v1/payments/" + id + "/cancel", token, key(), null, null);
            assertThat(cancelled.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(cancelled.body()).get("status").asString()).isEqualTo("CANCELLED");
        }

        JsonNode events = JSON.readTree(call("GET", "/v1/payments/" + id + "/events", token, null, null, null).body());
        assertThat(events.size()).isEqualTo(2);
        assertThat(events.get(0).get("previous_status").isNull()).isTrue();
        assertThat(events.get(0).get("new_status").asString()).isEqualTo("PENDING");
        assertThat(events.get(1).get("previous_status").asString()).isEqualTo("PENDING");
        assertThat(events.get(1).get("new_status").asString()).isEqualTo("CANCELLED");
        assertThat(events.get(1).get("reason").asString()).isEqualTo("cancelled by merchant");
        assertThat(outbox(id)).hasSize(2).allSatisfy(m -> assertThat(EventContract.violations(m)).isEmpty());

        String submitted = JSON.readTree(create(token, key(), payment("order-sent", 7000, "NGN", "CARD")).body()).get("id").asString();
        jdbc.sql("UPDATE payments SET status = 'ROUTED' WHERE id = ?::uuid").param(submitted).update();
        jdbc.sql("UPDATE payments SET status = 'SUBMITTED' WHERE id = ?::uuid").param(submitted).update();
        var late = call("POST", "/v1/payments/" + submitted + "/cancel", token, key(), null, null);
        assertThat(late.statusCode()).isEqualTo(409);
        assertThat(errorCode(late)).isEqualTo("INVALID_STATE");
        assertThat(JSON.readTree(call("GET", "/v1/payments/" + submitted, token, null, null, null).body()).get("status").asString())
                .isEqualTo("SUBMITTED");
    }

    @Test
    void currencyRegistryIsPublishedWithExponents() throws Exception {
        var r = call("GET", "/v1/currencies", accessToken("merchant-demo-a", DEMO_A_SECRET), null, null, null);
        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode list = JSON.readTree(r.body());
        assertThat(list.size()).isEqualTo(7);
        JsonNode ngn = null;
        for (JsonNode c : list) {
            if (c.get("code").asString().equals("NGN")) {
                ngn = c;
            }
        }
        assertThat(ngn).isNotNull();
        assertThat(ngn.get("name").asString()).isEqualTo("Nigerian naira");
        assertThat(ngn.get("exponent").asInt()).isEqualTo(2);
    }
}
