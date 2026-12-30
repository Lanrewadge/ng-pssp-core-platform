package ng.pssp.payment;

import static ng.pssp.payment.domain.PaymentStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ng.pssp.payment.domain.PaymentStatus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// The database enforces the payment lifecycle and writes events and outbox messages itself
@Testcontainers
class PaymentSchemaIT {

    private static final String ROLE = "payment_svc";
    private static final String PASSWORD = "payment-test-only";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    // How a test payment reaches each status
    private static final Map<PaymentStatus, List<PaymentStatus>> PATH = Map.of(
            PENDING, List.of(),
            ROUTED, List.of(ROUTED),
            SUBMITTED, List.of(ROUTED, SUBMITTED),
            UNKNOWN, List.of(ROUTED, SUBMITTED, UNKNOWN),
            SUCCEEDED, List.of(ROUTED, SUBMITTED, SUCCEEDED),
            DECLINED, List.of(ROUTED, SUBMITTED, DECLINED),
            FAILED, List.of(FAILED),
            CANCELLED, List.of(CANCELLED),
            RECONCILIATION_REQUIRED, List.of(ROUTED, SUBMITTED, UNKNOWN, RECONCILIATION_REQUIRED));

    @Container
    static final PostgreSQLContainer PG = Images.postgres();

    // Same shape as Azure: a non-superuser owns the database but has no rights on its public schema
    @BeforeAll
    static void migrate() throws SQLException {
        try (var c = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()); var st = c.createStatement()) {
            st.execute("CREATE ROLE " + ROLE + " LOGIN PASSWORD '" + PASSWORD + "'");
            st.execute("CREATE DATABASE payment_db OWNER " + ROLE);
        }
        try (var c = DriverManager.getConnection(url(), PG.getUsername(), PG.getPassword()); var st = c.createStatement()) {
            st.execute("ALTER SCHEMA public OWNER TO " + PG.getUsername());
            st.execute("REVOKE ALL ON SCHEMA public FROM PUBLIC");
        }
        Flyway.configure().dataSource(url(), ROLE, PASSWORD).schemas("payment").load().migrate();
    }

    private static String url() {
        return "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/payment_db";
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(url() + "?currentSchema=payment", ROLE, PASSWORD);
    }

    private static String one(Statement st, String sql) throws SQLException {
        try (var rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static UUID insert(Statement st) throws SQLException {
        return UUID.fromString(one(st, """
                INSERT INTO payments (merchant_id, merchant_code, merchant_reference, amount_minor, currency, payment_method, status,
                                      customer_reference, idempotency_key_hash, request_hash)
                VALUES ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'DEMO_A', 'order-1', 150000, 'NGN', 'CARD', 'PENDING', 'cust-1',
                        sha256(convert_to('%s', 'UTF8')), sha256(convert_to('request', 'UTF8')))
                RETURNING id
                """.formatted(UUID.randomUUID())));
    }

    private static void move(Statement st, UUID id, PaymentStatus to) throws SQLException {
        st.execute("UPDATE payments SET status = '" + to + "' WHERE id = '" + id + "'");
    }

    @Test
    void serviceRoleCannotUsePublicSchema() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute("CREATE TABLE public.x (id int)")).hasMessageContaining("permission denied");
            assertThat(one(st, "SELECT nspowner::regrole::text FROM pg_namespace WHERE nspname = 'payment'")).isEqualTo(ROLE);
        }
    }

    @Test
    void databaseAllowsExactlyTheTransitionsOfPaymentStatus() throws SQLException {
        List<String> mismatches = new ArrayList<>();
        try (var c = connect(); var st = c.createStatement()) {
            for (PaymentStatus from : PaymentStatus.values()) {
                for (PaymentStatus to : PaymentStatus.values()) {
                    if (from == to) {
                        continue;
                    }
                    UUID id = insert(st);
                    for (PaymentStatus step : PATH.get(from)) {
                        move(st, id, step);
                    }
                    boolean accepted;
                    try {
                        move(st, id, to);
                        accepted = true;
                    } catch (SQLException e) {
                        accepted = false;
                    }
                    if (accepted != from.canMoveTo(to)) {
                        mismatches.add(from + "->" + to + " db=" + accepted);
                    }
                }
            }
        }
        assertThat(mismatches).isEmpty();
    }

    @Test
    void finalPaymentsAndTheInstructionNeverChange() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            UUID id = insert(st);
            assertThatThrownBy(() -> st.execute("UPDATE payments SET amount_minor = 1, status = 'ROUTED' WHERE id = '" + id + "'"))
                    .hasMessageContaining("immutable");
            assertThatThrownBy(() -> st.execute("UPDATE payments SET provider_reference = 'x' WHERE id = '" + id + "'"))
                    .hasMessageContaining("only through a status transition");
            move(st, id, ROUTED);
            move(st, id, SUBMITTED);
            st.execute("UPDATE payments SET status = 'SUCCEEDED', provider_reference = 'BANK-REF-1', provider_id = 'bank-a' WHERE id = '" + id + "'");
            assertThatThrownBy(() -> st.execute("UPDATE payments SET status = 'UNKNOWN' WHERE id = '" + id + "'"))
                    .hasMessageContaining("final");
            assertThatThrownBy(() -> st.execute("DELETE FROM payments WHERE id = '" + id + "'")).hasMessageContaining("append-only");
            assertThat(one(st, "SELECT version FROM payments WHERE id = '" + id + "'")).isEqualTo("4");
        }
    }

    @Test
    void everyStatusChangeWritesOneEventAndOneValidOutboxMessage() throws SQLException {
        String correlation = UUID.randomUUID().toString();
        try (var c = connect(); var st = c.createStatement()) {
            st.execute("SELECT set_config('pssp.correlation_id', '" + correlation + "', false)");
            UUID id = insert(st);
            move(st, id, ROUTED);
            st.execute("SELECT set_config('pssp.status_reason', 'cancelled by merchant', false)");
            move(st, id, CANCELLED);

            assertThat(one(st, """
                    SELECT string_agg(event_version || ':' || coalesce(previous_status, '-') || '>' || new_status, ',' ORDER BY event_version)
                    FROM payment_events WHERE payment_id = '%s'
                    """.formatted(id))).isEqualTo("1:->PENDING,2:PENDING>ROUTED,3:ROUTED>CANCELLED");
            assertThat(one(st, "SELECT count(*) FROM outbox o JOIN payment_events e USING (event_id) WHERE e.payment_id = '" + id + "'"))
                    .isEqualTo("3");

            try (var rs = st.executeQuery("SELECT payload::text FROM outbox WHERE aggregate_id = '" + id + "' ORDER BY id")) {
                int version = 0;
                while (rs.next()) {
                    JsonNode payload = JSON.readTree(rs.getString(1));
                    version++;
                    assertThat(EventContract.violations(payload)).as(payload.toString()).isEmpty();
                    assertThat(payload.get("aggregate_version").asInt()).isEqualTo(version);
                    assertThat(payload.get("correlation_id").asString()).isEqualTo(correlation);
                    assertThat(payload.at("/data/amount").asLong()).isEqualTo(150000);
                }
                assertThat(version).isEqualTo(3);
            }
            assertThat(one(st, "SELECT payload #>> '{data,reason}' FROM outbox WHERE aggregate_id = '" + id + "' ORDER BY id DESC LIMIT 1"))
                    .isEqualTo("cancelled by merchant");
        }
    }

    @Test
    void eventsAndOutboxCannotBeRewritten() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            UUID id = insert(st);
            assertThatThrownBy(() -> st.execute("UPDATE payment_events SET reason = 'x'")).hasMessageContaining("append-only");
            assertThatThrownBy(() -> st.execute("DELETE FROM payment_events")).hasMessageContaining("append-only");
            assertThatThrownBy(() -> st.execute("TRUNCATE payment_events CASCADE")).hasMessageContaining("append-only");

            String where = " WHERE aggregate_id = '" + id + "'";
            assertThatThrownBy(() -> st.execute("DELETE FROM outbox" + where)).hasMessageContaining("unpublished");
            assertThatThrownBy(() -> st.execute("UPDATE outbox SET payload = '{}'" + where)).hasMessageContaining("published once");
            st.execute("UPDATE outbox SET published_at = now()" + where);
            assertThatThrownBy(() -> st.execute("UPDATE outbox SET published_at = now()" + where)).hasMessageContaining("published once");
            st.execute("DELETE FROM outbox" + where);
        }
    }

    @Test
    void attemptsAllowOneSuccessAndUniqueReferences() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            UUID id = insert(st);
            st.execute("INSERT INTO payment_attempts (payment_id, attempt_number, provider_id, external_reference, status) VALUES ('"
                    + id + "', 1, 'bank-a', 'PSSP-" + id + "-1', 'SUCCEEDED')");
            assertThatThrownBy(() -> st.execute("INSERT INTO payment_attempts (payment_id, attempt_number, provider_id, external_reference, status) VALUES ('"
                    + id + "', 2, 'bank-b', 'PSSP-" + id + "-2', 'SUCCEEDED')")).hasMessageContaining("payment_attempts_one_success_uk");
            UUID other = insert(st);
            assertThatThrownBy(() -> st.execute("INSERT INTO payment_attempts (payment_id, attempt_number, provider_id, external_reference) VALUES ('"
                    + other + "', 1, 'bank-a', 'PSSP-" + id + "-1')")).hasMessageContaining("payment_attempts_reference_uk");
            assertThatThrownBy(() -> st.execute("UPDATE payment_attempts SET status = 'FAILED' WHERE payment_id = '" + id + "'"))
                    .hasMessageContaining("final");
        }
    }

    @Test
    void constraintsRejectBadPayments() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            String insert = """
                    INSERT INTO payments (merchant_id, merchant_code, merchant_reference, amount_minor, currency, payment_method, status,
                                          customer_reference, idempotency_key_hash, request_hash)
                    VALUES ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'DEMO_A', 'order-1', %d, '%s', 'CARD', '%s', 'cust-1',
                            sha256(convert_to('%s', 'UTF8')), sha256(convert_to('request', 'UTF8')))
                    """;
            assertThatThrownBy(() -> st.execute(insert.formatted(0, "NGN", "PENDING", "k0"))).hasMessageContaining("amount_minor");
            assertThatThrownBy(() -> st.execute(insert.formatted(1, "XXX", "PENDING", "k1"))).hasMessageContaining("foreign key");
            assertThatThrownBy(() -> st.execute(insert.formatted(1, "NGN", "SUCCEEDED", "k2"))).hasMessageContaining("start as PENDING");
            st.execute(insert.formatted(1, "NGN", "PENDING", "same-key"));
            assertThatThrownBy(() -> st.execute(insert.formatted(2, "NGN", "PENDING", "same-key"))).hasMessageContaining("payments_idempotency");
        }
    }
}
