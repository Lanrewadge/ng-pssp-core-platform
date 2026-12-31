package ng.pssp.mockbank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import ng.pssp.mockbank.security.Signatures;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// End to end against real Postgres; a local HTTP server receives the bank's callbacks
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MockBankFlowIT {

    private static final String CLIENT_SECRET = "bank-client-test-only";
    private static final String CALLBACK_SECRET = "bank-callback-test-only";
    private static final String ADMIN_TOKEN = "bank-admin-test-only";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer PG = Images.postgres();

    record Received(Map<String, List<String>> headers, String body) {
    }

    static final ConcurrentLinkedQueue<Received> CALLBACKS = new ConcurrentLinkedQueue<>();
    static final HttpServer RECEIVER = startReceiver();

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcClient jdbc;

    static HttpServer startReceiver() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            s.createContext("/callbacks", ex -> {
                CALLBACKS.add(new Received(ex.getRequestHeaders(), new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                ex.sendResponseHeaders(204, -1);
                ex.close();
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @AfterAll
    static void stopReceiver() {
        RECEIVER.stop(0);
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("bank.client-secret", () -> CLIENT_SECRET);
        r.add("bank.callback-secret", () -> CALLBACK_SECRET);
        r.add("bank.admin-token", () -> ADMIN_TOKEN);
        r.add("bank.callback.allowed-hosts", () -> "localhost");
        r.add("bank.callback.poll-interval", () -> "PT0.2S");
        r.add("bank.profile.latency.min-ms", () -> "0");
        r.add("bank.profile.latency.median-ms", () -> "0");
        r.add("bank.profile.callback-delay-ms", () -> "0");
    }

    HttpResponse<String> signed(String method, String path, String body, String secret, long timestamp, Duration timeout) throws Exception {
        String ts = Long.toString(timestamp);
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .header("X-Bank-Client", "payment-service")
                .header("X-Bank-Timestamp", ts)
                .header("X-Bank-Signature", Signatures.sign(secret, ts, method, path, body == null ? "" : body))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (timeout != null) {
            b.timeout(timeout);
        }
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> debit(String body) throws Exception {
        return signed("POST", "/v1/debits", body, CLIENT_SECRET, Instant.now().getEpochSecond(), null);
    }

    HttpResponse<String> enquire(String ref) throws Exception {
        return signed("GET", "/v1/debits/" + ref, null, CLIENT_SECRET, Instant.now().getEpochSecond(), null);
    }

    HttpResponse<String> admin(String method, String path, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            b.header("X-Admin-Token", token);
        }
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    void profile(double success, double unavailable, double timeoutAfterDebit, int hangMs, double duplicateCallbacks) throws Exception {
        var r = admin("PUT", "/v1/admin/profile", ADMIN_TOKEN, """
                {"success_rate":%s,"latency":{"min_ms":0,"median_ms":0,"max_ms":0},"unavailable_rate":%s,"outage_windows":[],
                 "timeout_after_debit_rate":%s,"hang_ms":%d,"callback_delay_ms":0,"duplicate_callback_rate":%s,"seed":42}
                """.formatted(success, unavailable, timeoutAfterDebit, hangMs, duplicateCallbacks));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    static String ref() {
        return "PSSP-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    static String body(String ref, long amount, String callbackUrl) {
        return """
                {"external_reference":"%s","amount_minor":%d,"currency":"NGN","payment_method":"CARD",
                 "merchant_id":"0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001"%s}
                """.formatted(ref, amount, callbackUrl == null ? "" : ",\"callback_url\":\"" + callbackUrl + "\"");
    }

    long debitsFor(String ref) {
        return jdbc.sql("SELECT count(*) FROM debits WHERE external_reference = ?").param(ref).query(Long.class).single();
    }

    static String code(HttpResponse<String> r) {
        return JSON.readTree(r.body()).at("/error/code").asString();
    }

    @Test
    void successfulDebitIsRecordedOnceAndAnsweredTheSameWay() throws Exception {
        profile(1, 0, 0, 0, 0);
        String ref = ref();
        var first = debit(body(ref, 250000, null));
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        JsonNode result = JSON.readTree(first.body());
        assertThat(result.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(result.get("bank_reference").asString()).startsWith("BKA-");
        assertThat(result.get("decline_code").isNull()).isTrue();

        assertThat(JSON.readTree(debit(body(ref, 250000, null)).body())).isEqualTo(result);
        var enquiry = enquire(ref);
        assertThat(enquiry.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(enquiry.body())).isEqualTo(result);
        assertThat(debitsFor(ref)).isEqualTo(1);

        var conflict = debit(body(ref, 250001, null));
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(code(conflict)).isEqualTo("REFERENCE_CONFLICT");
    }

    @Test
    void unsignedTamperedOrStaleRequestsAreRejectedAndNothingIsRecorded() throws Exception {
        profile(1, 0, 0, 0, 0);
        String ref = ref();
        String body = body(ref, 1000, null);
        long now = Instant.now().getEpochSecond();

        var unsigned = HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/debits"))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(unsigned.statusCode()).isEqualTo(401);
        assertThat(code(unsigned)).isEqualTo("UNAUTHORIZED");
        assertThat(signed("POST", "/v1/debits", body, "wrong-secret", now, null).statusCode()).isEqualTo(401);
        assertThat(signed("POST", "/v1/debits", body, CLIENT_SECRET, now - 301, null).statusCode()).as("stale").isEqualTo(401);

        String ts = Long.toString(now);
        var tampered = HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/debits"))
                .header("Content-Type", "application/json")
                .header("X-Bank-Client", "payment-service")
                .header("X-Bank-Timestamp", ts)
                .header("X-Bank-Signature", Signatures.sign(CLIENT_SECRET, ts, "POST", "/v1/debits", body))
                .POST(HttpRequest.BodyPublishers.ofString(body.replace("1000", "9000"))).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(tampered.statusCode()).as("amount changed after signing").isEqualTo(401);

        var otherClient = HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/debits"))
                .header("Content-Type", "application/json")
                .header("X-Bank-Client", "someone-else")
                .header("X-Bank-Timestamp", ts)
                .header("X-Bank-Signature", Signatures.sign(CLIENT_SECRET, ts, "POST", "/v1/debits", body))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(otherClient.statusCode()).isEqualTo(401);

        assertThat(debitsFor(ref)).isZero();
        assertThat(enquire(ref).statusCode()).isEqualTo(404);
    }

    @Test
    void tenConcurrentRequestsForOneReferenceDebitOnce() throws Exception {
        profile(1, 0, 0, 0, 0);
        String ref = ref();
        String body = body(ref, 33000, null);
        List<HttpResponse<String>> responses = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<HttpResponse<String>>> calls = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                calls.add(() -> debit(body));
            }
            for (Future<HttpResponse<String>> f : pool.invokeAll(calls)) {
                responses.add(f.get());
            }
        }
        assertThat(responses).extracting(HttpResponse::statusCode).containsOnly(200);
        assertThat(responses.stream().map(r -> JSON.readTree(r.body()).get("bank_reference").asString()).distinct()).hasSize(1);
        assertThat(debitsFor(ref)).isEqualTo(1);
    }

    @Test
    void declinesAreRecordedButMoveNoMoney() throws Exception {
        long before = succeededNgn();
        profile(0, 0, 0, 0, 0);
        String ref = ref();
        JsonNode declined = JSON.readTree(debit(body(ref, 5000, null)).body());
        assertThat(declined.get("status").asString()).isEqualTo("DECLINED");
        assertThat(declined.get("decline_code").asString()).isIn("INSUFFICIENT_FUNDS", "DO_NOT_HONOUR");

        profile(1, 0, 0, 0, 0);
        assertThat(JSON.readTree(debit(body(ref, 5000, null)).body()).get("status").asString())
                .as("a processed reference keeps its outcome").isEqualTo("DECLINED");
        assertThat(succeededNgn()).isEqualTo(before);
    }

    long succeededNgn() throws Exception {
        JsonNode summary = JSON.readTree(admin("GET", "/v1/admin/ledger/summary", ADMIN_TOKEN, null).body());
        for (JsonNode row : summary) {
            if (row.get("currency").asString().equals("NGN")) {
                return row.get("succeeded_amount_minor").asLong();
            }
        }
        return 0;
    }

    @Test
    void unavailableBankRefusesBeforeProcessing() throws Exception {
        profile(1, 1, 0, 0, 0);
        String ref = ref();
        var refused = debit(body(ref, 1000, null));
        assertThat(refused.statusCode()).isEqualTo(503);
        assertThat(code(refused)).isEqualTo("BANK_UNAVAILABLE");
        profile(1, 0, 0, 0, 0);
        var enquiry = enquire(ref);
        assertThat(enquiry.statusCode()).as("not processed is definitive").isEqualTo(404);
        assertThat(code(enquiry)).isEqualTo("DEBIT_NOT_FOUND");
    }

    @Test
    void timeoutAfterDebitIsResolvedByEnquiry() throws Exception {
        profile(1, 0, 1, 4000, 0);
        String ref = ref();
        assertThatThrownBy(() -> signed("POST", "/v1/debits", body(ref, 77000, null), CLIENT_SECRET, Instant.now().getEpochSecond(),
                Duration.ofSeconds(1))).isInstanceOf(HttpTimeoutException.class);
        var enquiry = enquire(ref);
        assertThat(enquiry.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(enquiry.body()).get("status").asString()).as("the bank debited before going silent").isEqualTo("SUCCEEDED");
        assertThat(debitsFor(ref)).isEqualTo(1);
    }

    @Test
    void callbacksAreSignedAndMayArriveTwice() throws Exception {
        profile(1, 0, 0, 0, 1);
        String ref = ref();
        String url = "http://localhost:" + RECEIVER.getAddress().getPort() + "/callbacks";
        assertThat(debit(body(ref, 12000, url)).statusCode()).isEqualTo(200);

        List<Received> mine = new ArrayList<>();
        for (int i = 0; i < 100 && mine.size() < 2; i++) {
            Thread.sleep(100);
            mine = CALLBACKS.stream().filter(c -> c.body().contains(ref)).toList();
        }
        assertThat(mine).hasSize(2);
        for (Received c : mine) {
            String ts = c.headers().get("X-bank-timestamp").getFirst();
            String sig = c.headers().get("X-bank-signature").getFirst();
            assertThat(Signatures.matches(CALLBACK_SECRET, sig, ts, c.body())).isTrue();
            JsonNode n = JSON.readTree(c.body());
            assertThat(n.get("bank_id").asString()).isEqualTo("bank-a");
            assertThat(n.get("status").asString()).isEqualTo("SUCCEEDED");
        }
        assertThat(JSON.readTree(mine.get(0).body()).get("notification_id")).isEqualTo(JSON.readTree(mine.get(1).body()).get("notification_id"));

        var notAllowed = debit(body(ref(), 100, "http://attacker.example/steal"));
        assertThat(notAllowed.statusCode()).as("callback host must be on the allow-list").isEqualTo(400);
    }

    @Test
    void simulationControlNeedsTheAdminToken() throws Exception {
        assertThat(admin("GET", "/v1/admin/profile", null, null).statusCode()).isEqualTo(401);
        assertThat(admin("GET", "/v1/admin/profile", "wrong", null).statusCode()).isEqualTo(401);
        assertThat(admin("GET", "/v1/admin/ledger/summary", null, null).statusCode()).isEqualTo(401);
        var inconsistent = admin("PUT", "/v1/admin/profile", ADMIN_TOKEN, """
                {"success_rate":1,"latency":{"min_ms":500,"median_ms":100,"max_ms":1000},"unavailable_rate":0,"outage_windows":[],
                 "timeout_after_debit_rate":0,"hang_ms":0,"callback_delay_ms":0,"duplicate_callback_rate":0,"seed":1}
                """);
        assertThat(inconsistent.statusCode()).isEqualTo(400);
        assertThat(admin("PUT", "/v1/admin/profile", ADMIN_TOKEN, "{\"success_rate\":2}").statusCode()).isEqualTo(400);
        assertThat(admin("GET", "/v1/admin/profile", ADMIN_TOKEN, null).statusCode()).isEqualTo(200);
    }
}
