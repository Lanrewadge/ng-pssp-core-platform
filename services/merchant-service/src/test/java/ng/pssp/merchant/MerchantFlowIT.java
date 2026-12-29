package ng.pssp.merchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import ng.pssp.merchant.v1.CheckPaymentEligibilityRequest;
import ng.pssp.merchant.v1.CheckPaymentEligibilityResponse;
import ng.pssp.merchant.v1.GetMerchantRequest;
import ng.pssp.merchant.v1.IneligibilityReason;
import ng.pssp.merchant.v1.MerchantServiceGrpc;
import ng.pssp.merchant.v1.PaymentMethod;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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

// End to end against real Postgres and Keycloak with the repository's realm import
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MerchantFlowIT {

    private static final String OPERATOR_SECRET = "pssp-operator-test-only";
    private static final String PAYMENT_SECRET = "payment-service-test-only";
    private static final int GRPC_PORT = freePort();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer PG = Images.postgres();

    @Container
    static final GenericContainer<?> KEYCLOAK = new GenericContainer<>(Images.KEYCLOAK)
            .withCommand("start-dev", "--import-realm", "--health-enabled=true")
            .withEnv("MERCHANT_DEMO_A_SECRET", "merchant-demo-a-test-only")
            .withEnv("MERCHANT_DEMO_B_SECRET", "merchant-demo-b-test-only")
            .withEnv("MERCHANT_SERVICE_CLIENT_SECRET", "merchant-service-test-only")
            .withEnv("PSSP_OPERATOR_SECRET", OPERATOR_SECRET)
            .withEnv("PAYMENT_SERVICE_SECRET", PAYMENT_SECRET)
            .withCopyFileToContainer(MountableFile.forHostPath(Path.of("../../infrastructure/local/keycloak/realm-pssp.json")),
                    "/opt/keycloak/data/import/realm-pssp.json")
            .withExposedPorts(8080, 9000)
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).withStartupTimeout(Duration.ofMinutes(8)));

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static ManagedChannel channel;

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("pssp.security.issuer", () -> keycloakUrl() + "/realms/pssp");
        r.add("pssp.keycloak.base-url", MerchantFlowIT::keycloakUrl);
        r.add("pssp.keycloak.client-secret", () -> "merchant-service-test-only");
        r.add("pssp.keycloak.reconcile-interval", () -> "PT1H");
        r.add("spring.grpc.server.port", () -> GRPC_PORT);
    }

    static String keycloakUrl() {
        return "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
    }

    static int freePort() {
        try (var s = new ServerSocket(0)) {
            return s.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void close() throws InterruptedException {
        if (channel != null) {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    static HttpResponse<String> token(String clientId, String secret) throws Exception {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        return HTTP.send(HttpRequest.newBuilder(URI.create(keycloakUrl() + "/realms/pssp/protocol/openid-connect/token"))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials"))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    static String accessToken(String clientId, String secret) throws Exception {
        HttpResponse<String> r = token(clientId, secret);
        assertThat(r.statusCode()).as("token for %s", clientId).isEqualTo(200);
        return JSON.readTree(r.body()).get("access_token").asString();
    }

    static JsonNode claims(String jwt) {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    HttpResponse<String> call(String method, String path, String bearer, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            b.header("Authorization", "Bearer " + bearer);
        }
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static MerchantServiceGrpc.MerchantServiceBlockingStub grpc(String bearer) {
        if (channel == null) {
            channel = ManagedChannelBuilder.forAddress("localhost", GRPC_PORT).usePlaintext().build();
        }
        var stub = MerchantServiceGrpc.newBlockingStub(channel).withDeadlineAfter(10, TimeUnit.SECONDS);
        if (bearer == null) {
            return stub;
        }
        Metadata md = new Metadata();
        md.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + bearer);
        return stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(md));
    }

    static CheckPaymentEligibilityResponse eligibility(String bearer, String code, long amount, String currency, PaymentMethod method) {
        return grpc(bearer).checkPaymentEligibility(CheckPaymentEligibilityRequest.newBuilder()
                .setMerchantCode(code).setAmountMinor(amount).setCurrency(currency).setPaymentMethod(method).build());
    }

    static String newMerchantSecret;

    @Test
    @Order(1)
    void serviceTokensCarryRolesAndAudience() throws Exception {
        JsonNode op = claims(accessToken("pssp-operator", OPERATOR_SECRET));
        assertThat(op.get("aud").toString()).contains("pssp-internal");
        assertThat(op.get("roles").toString()).contains("operator").doesNotContain("pssp-service");
        JsonNode merchant = claims(accessToken("merchant-demo-a", "merchant-demo-a-test-only"));
        assertThat(merchant.get("azp").asString()).isEqualTo("merchant-demo-a");
        assertThat(merchant.get("aud").toString()).contains("pssp-api");
        assertThat(merchant.has("roles")).isFalse();
    }

    @Test
    @Order(2)
    void demoMerchantReadsItsOwnConfiguration() throws Exception {
        var r = call("GET", "/v1/merchants/me", accessToken("merchant-demo-a", "merchant-demo-a-test-only"), null);
        assertThat(r.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(r.body());
        assertThat(body.get("merchant_code").asString()).isEqualTo("DEMO_A");
        assertThat(body.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(body.has("max_amount_minor")).isFalse();
        assertThat(r.headers().firstValue("X-Correlation-ID")).isPresent();
    }

    @Test
    @Order(3)
    void accessIsDeniedAcrossRoles() throws Exception {
        String merchant = accessToken("merchant-demo-a", "merchant-demo-a-test-only");
        String operator = accessToken("pssp-operator", OPERATOR_SECRET);
        String payment = accessToken("payment-service", PAYMENT_SECRET);
        assertThat(call("GET", "/internal/v1/merchants", null, null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/internal/v1/merchants", "not-a-jwt", null).statusCode()).isEqualTo(401);
        assertThat(call("GET", "/internal/v1/merchants", merchant, null).statusCode()).isEqualTo(403);
        assertThat(call("GET", "/internal/v1/merchants", payment, null).statusCode()).isEqualTo(403);
        var forbidden = call("GET", "/v1/merchants/me", operator, null);
        assertThat(forbidden.statusCode()).isEqualTo(403);
        assertThat(JSON.readTree(forbidden.body()).at("/error/code").asString()).isEqualTo("FORBIDDEN");
        assertThatThrownBy(() -> eligibility(null, "DEMO_A", 100, "NGN", PaymentMethod.PAYMENT_METHOD_CARD))
                .isInstanceOfSatisfying(StatusRuntimeException.class, e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
        assertThatThrownBy(() -> eligibility(merchant, "DEMO_A", 100, "NGN", PaymentMethod.PAYMENT_METHOD_CARD))
                .isInstanceOfSatisfying(StatusRuntimeException.class, e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.PERMISSION_DENIED));
        assertThatThrownBy(() -> eligibility(operator, "DEMO_A", 100, "NGN", PaymentMethod.PAYMENT_METHOD_CARD))
                .isInstanceOfSatisfying(StatusRuntimeException.class, e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.PERMISSION_DENIED));
    }

    @Test
    @Order(4)
    void operatorOnboardsMerchantAndClientIsProvisioned() throws Exception {
        String operator = accessToken("pssp-operator", OPERATOR_SECRET);
        var created = call("POST", "/internal/v1/merchants", operator, """
                {"merchant_code":"ACME_PAY","legal_name":"Acme Pay Ltd","country_code":"NG",
                 "currencies":["NGN","USD"],"payment_methods":["CARD","BANK_TRANSFER"],"max_amount_minor":250000}
                """);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        assertThat(created.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        JsonNode body = JSON.readTree(created.body());
        assertThat(body.at("/merchant/status").asString()).isEqualTo("PENDING");
        assertThat(body.at("/credentials/client_id").asString()).isEqualTo("merchant-acme-pay");
        newMerchantSecret = body.at("/credentials/client_secret").asString();
        assertThat(newMerchantSecret).hasSizeGreaterThan(20);

        assertThat(call("POST", "/internal/v1/merchants", operator, """
                {"merchant_code":"ACME_PAY","legal_name":"Again","country_code":"NG",
                 "currencies":["NGN"],"payment_methods":["CARD"],"max_amount_minor":1}
                """).statusCode()).isEqualTo(409);
        var badCurrency = call("POST", "/internal/v1/merchants", operator, """
                {"merchant_code":"ODD_CUR","legal_name":"Odd","country_code":"NG",
                 "currencies":["XYZ"],"payment_methods":["CARD"],"max_amount_minor":1}
                """);
        assertThat(badCurrency.statusCode()).isEqualTo(422);
        assertThat(token("merchant-odd-cur", "x").statusCode()).isEqualTo(401);
        assertThat(call("POST", "/internal/v1/merchants", operator, "{\"merchant_code\":\"bad code\"}").statusCode()).isEqualTo(400);

        assertThat(token("merchant-acme-pay", newMerchantSecret).statusCode()).as("pending merchant cannot get tokens").isNotEqualTo(200);
        String payment = accessToken("payment-service", PAYMENT_SECRET);
        assertThat(eligibility(payment, "ACME_PAY", 100, "NGN", PaymentMethod.PAYMENT_METHOD_CARD).getReason())
                .isEqualTo(IneligibilityReason.INELIGIBILITY_REASON_MERCHANT_NOT_ACTIVE);
    }

    @Test
    @Order(5)
    void activatedMerchantGetsTokensAndIsEligible() throws Exception {
        String operator = accessToken("pssp-operator", OPERATOR_SECRET);
        assertThat(call("POST", "/internal/v1/merchants/ACME_PAY/activate", operator, null).statusCode()).isEqualTo(200);
        String merchantToken = accessToken("merchant-acme-pay", newMerchantSecret);
        JsonNode c = claims(merchantToken);
        assertThat(c.get("azp").asString()).isEqualTo("merchant-acme-pay");
        assertThat(c.get("aud").toString()).contains("pssp-api");
        assertThat(c.get("scope").asString()).contains("payments:write");

        var me = call("GET", "/v1/merchants/me", merchantToken, null);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(me.body()).get("currencies").toString()).isEqualTo("[\"NGN\",\"USD\"]");

        String payment = accessToken("payment-service", PAYMENT_SECRET);
        var ok = eligibility(payment, "ACME_PAY", 250000, "NGN", PaymentMethod.PAYMENT_METHOD_CARD);
        assertThat(ok.getEligible()).isTrue();
        assertThat(ok.getMerchantId()).isNotBlank();
        assertThat(eligibility(payment, "ACME_PAY", 250001, "NGN", PaymentMethod.PAYMENT_METHOD_CARD).getReason())
                .isEqualTo(IneligibilityReason.INELIGIBILITY_REASON_AMOUNT_ABOVE_LIMIT);
        assertThat(eligibility(payment, "ACME_PAY", 1, "GHS", PaymentMethod.PAYMENT_METHOD_CARD).getReason())
                .isEqualTo(IneligibilityReason.INELIGIBILITY_REASON_CURRENCY_NOT_ALLOWED);
        assertThat(eligibility(payment, "ACME_PAY", 1, "NGN", PaymentMethod.PAYMENT_METHOD_MOBILE_MONEY).getReason())
                .isEqualTo(IneligibilityReason.INELIGIBILITY_REASON_METHOD_NOT_ALLOWED);
        assertThat(eligibility(payment, "NOPE_1", 1, "NGN", PaymentMethod.PAYMENT_METHOD_CARD).getReason())
                .isEqualTo(IneligibilityReason.INELIGIBILITY_REASON_MERCHANT_NOT_FOUND);
        assertThatThrownBy(() -> eligibility(payment, "ACME_PAY", 0, "NGN", PaymentMethod.PAYMENT_METHOD_CARD))
                .isInstanceOfSatisfying(StatusRuntimeException.class, e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
        assertThat(grpc(payment).getMerchant(GetMerchantRequest.newBuilder().setMerchantCode("ACME_PAY").build())
                .getMerchant().getMaxAmountMinor()).isEqualTo(250000);
    }

    @Test
    @Order(6)
    void suspensionBlocksTokensAndPaymentsButKeepsHistoryReadable() throws Exception {
        String operator = accessToken("pssp-operator", OPERATOR_SECRET);
        String merchantToken = accessToken("merchant-acme-pay", newMerchantSecret);
        assertThat(call("POST", "/internal/v1/merchants/ACME_PAY/suspend", operator, "{}").statusCode()).isEqualTo(400);
        var suspended = call("POST", "/internal/v1/merchants/ACME_PAY/suspend", operator, "{\"reason\":\"chargeback review\"}");
        assertThat(suspended.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(suspended.body()).get("status").asString()).isEqualTo("SUSPENDED");
        assertThat(call("POST", "/internal/v1/merchants/ACME_PAY/suspend", operator, "{\"reason\":\"again\"}").statusCode()).isEqualTo(409);

        assertThat(token("merchant-acme-pay", newMerchantSecret).statusCode()).isNotEqualTo(200);
        String payment = accessToken("payment-service", PAYMENT_SECRET);
        assertThat(eligibility(payment, "ACME_PAY", 100, "NGN", PaymentMethod.PAYMENT_METHOD_CARD).getReason())
                .isEqualTo(IneligibilityReason.INELIGIBILITY_REASON_MERCHANT_SUSPENDED);
        assertThat(call("GET", "/v1/merchants/me", merchantToken, null).statusCode()).isEqualTo(200);

        var history = call("GET", "/internal/v1/merchants/ACME_PAY/status-history", operator, null);
        assertThat(history.statusCode()).isEqualTo(200);
        JsonNode h = JSON.readTree(history.body());
        assertThat(h.size()).isEqualTo(3);
        assertThat(h.get(2).get("reason").asString()).isEqualTo("chargeback review");
        assertThat(h.get(2).get("changed_by").asString()).isEqualTo("pssp-operator");
    }

    @Test
    @Order(7)
    void reactivationRestoresAccessAndSettingsCanChange() throws Exception {
        String operator = accessToken("pssp-operator", OPERATOR_SECRET);
        assertThat(call("POST", "/internal/v1/merchants/ACME_PAY/reactivate", operator, null).statusCode()).isEqualTo(200);
        assertThat(token("merchant-acme-pay", newMerchantSecret).statusCode()).isEqualTo(200);
        var patched = call("PATCH", "/internal/v1/merchants/ACME_PAY", operator, "{\"currencies\":[\"GHS\"],\"max_amount_minor\":5}");
        assertThat(patched.statusCode()).isEqualTo(200);
        String payment = accessToken("payment-service", PAYMENT_SECRET);
        assertThat(eligibility(payment, "ACME_PAY", 5, "GHS", PaymentMethod.PAYMENT_METHOD_BANK_TRANSFER).getEligible()).isTrue();
        assertThat(eligibility(payment, "ACME_PAY", 5, "NGN", PaymentMethod.PAYMENT_METHOD_BANK_TRANSFER).getReason())
                .isEqualTo(IneligibilityReason.INELIGIBILITY_REASON_CURRENCY_NOT_ALLOWED);
        assertThat(call("GET", "/internal/v1/merchants?status=ACTIVE", operator, null).body()).contains("ACME_PAY", "DEMO_A");
        assertThat(call("GET", "/internal/v1/merchants/NOPE_1", operator, null).statusCode()).isEqualTo(404);
    }
}
