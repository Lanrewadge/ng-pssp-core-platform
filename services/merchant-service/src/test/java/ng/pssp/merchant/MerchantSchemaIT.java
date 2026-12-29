package ng.pssp.merchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

// The database itself enforces the lifecycle and keeps an append-only status history
@Testcontainers
class MerchantSchemaIT {

    private static final String ROLE = "merchant_svc";
    private static final String PASSWORD = "merchant-test-only";

    @Container
    static final PostgreSQLContainer PG = Images.postgres();

    // Same shape as Azure: a non-superuser owns the database but has no rights on its public schema
    @BeforeAll
    static void migrate() throws SQLException {
        try (var c = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()); var st = c.createStatement()) {
            st.execute("CREATE ROLE " + ROLE + " LOGIN PASSWORD '" + PASSWORD + "'");
            st.execute("CREATE DATABASE merchant_db OWNER " + ROLE);
        }
        try (var c = DriverManager.getConnection(url(), PG.getUsername(), PG.getPassword()); var st = c.createStatement()) {
            st.execute("ALTER SCHEMA public OWNER TO " + PG.getUsername());
            st.execute("REVOKE ALL ON SCHEMA public FROM PUBLIC");
        }
        Flyway.configure().dataSource(url(), ROLE, PASSWORD).schemas("merchant").load().migrate();
    }

    private static String url() {
        return "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/merchant_db";
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(url() + "?currentSchema=merchant", ROLE, PASSWORD);
    }

    @Test
    void serviceRoleCannotUsePublicSchema() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute("CREATE TABLE public.x (id int)")).hasMessageContaining("permission denied");
            assertThat(one(st, "SELECT nspowner::regrole::text FROM pg_namespace WHERE nspname = 'merchant'")).isEqualTo(ROLE);
        }
    }

    private static String one(Statement st, String sql) throws SQLException {
        try (var rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    void demoMerchantsAreSeededActiveWithHistory() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            assertThat(one(st, "SELECT string_agg(merchant_code || ':' || status, ',' ORDER BY merchant_code) FROM merchants WHERE merchant_code LIKE 'DEMO_%'"))
                    .isEqualTo("DEMO_A:ACTIVE,DEMO_B:ACTIVE");
            assertThat(one(st, "SELECT count(*) FROM merchant_status_history h JOIN merchants m ON m.id = h.merchant_id WHERE m.merchant_code LIKE 'DEMO_%'")).isEqualTo("2");
        }
    }

    @Test
    void onlyDocumentedTransitionsAreAllowed() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            st.execute("""
                    INSERT INTO merchants (id, merchant_code, legal_name, country_code, max_amount_minor, keycloak_client_id)
                    VALUES ('00000000-0000-0000-0000-0000000000a1', 'LIFE_1', 'Life One', 'NG', 100, 'merchant-life-1')
                    """);
            assertThatThrownBy(() -> st.execute("UPDATE merchants SET status = 'SUSPENDED' WHERE merchant_code = 'LIFE_1'"))
                    .hasMessageContaining("invalid merchant status transition PENDING -> SUSPENDED");
            st.execute("SELECT set_config('pssp.actor', 'pssp-operator', false), set_config('pssp.status_reason', 'kyc review', false)");
            st.execute("UPDATE merchants SET status = 'ACTIVE' WHERE merchant_code = 'LIFE_1'");
            st.execute("UPDATE merchants SET status = 'SUSPENDED' WHERE merchant_code = 'LIFE_1'");
            assertThatThrownBy(() -> st.execute("UPDATE merchants SET status = 'PENDING' WHERE merchant_code = 'LIFE_1'"))
                    .hasMessageContaining("SUSPENDED -> PENDING");
            assertThatThrownBy(() -> st.execute("UPDATE merchants SET merchant_code = 'LIFE_2' WHERE merchant_code = 'LIFE_1'"))
                    .hasMessageContaining("immutable");
            assertThat(one(st, """
                    SELECT string_agg(coalesce(from_status, '-') || '>' || to_status || '@' || changed_by, ',' ORDER BY h.id)
                    FROM merchant_status_history h JOIN merchants m ON m.id = h.merchant_id WHERE m.merchant_code = 'LIFE_1'
                    """)).isEqualTo("->PENDING@system,PENDING>ACTIVE@pssp-operator,ACTIVE>SUSPENDED@pssp-operator");
            assertThat(one(st, "SELECT version FROM merchants WHERE merchant_code = 'LIFE_1'")).isEqualTo("2");
        }
    }

    @Test
    void statusHistoryIsAppendOnly() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute("UPDATE merchant_status_history SET reason = 'x'")).hasMessageContaining("append-only");
            assertThatThrownBy(() -> st.execute("DELETE FROM merchant_status_history")).hasMessageContaining("append-only");
            assertThatThrownBy(() -> st.execute("TRUNCATE merchant_status_history CASCADE")).hasMessageContaining("append-only");
        }
    }

    @Test
    void constraintsRejectBadData() throws SQLException {
        try (var c = connect(); var st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute("""
                    INSERT INTO merchants (id, merchant_code, legal_name, country_code, max_amount_minor, keycloak_client_id)
                    VALUES (gen_random_uuid(), 'BAD_1', 'Bad', 'NG', 0, 'merchant-bad-1')
                    """)).hasMessageContaining("max_amount_minor");
            assertThatThrownBy(() -> st.execute(
                    "INSERT INTO merchant_currencies VALUES ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'XXX')"))
                    .hasMessageContaining("foreign key");
            assertThatThrownBy(() -> st.execute(
                    "INSERT INTO merchant_payment_methods VALUES ('0b6f6a2e-5d1c-4c34-9d8e-7a1f00000001', 'CHEQUE')"))
                    .hasMessageContaining("payment_method");
        }
    }
}
