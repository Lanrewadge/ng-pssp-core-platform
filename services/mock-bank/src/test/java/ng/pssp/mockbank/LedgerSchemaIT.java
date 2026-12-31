package ng.pssp.mockbank;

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

// Each bank keeps its own append-only ledger in its own schema of mockbank_db
@Testcontainers
class LedgerSchemaIT {

    private static final String ROLE = "mockbank_svc";
    private static final String PASSWORD = "mockbank-test-only";

    @Container
    static final PostgreSQLContainer PG = Images.postgres();

    // Same shape as Azure: a non-superuser owns the database but has no rights on its public schema
    @BeforeAll
    static void migrate() throws SQLException {
        try (var c = DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()); var st = c.createStatement()) {
            st.execute("CREATE ROLE " + ROLE + " LOGIN PASSWORD '" + PASSWORD + "'");
            st.execute("CREATE DATABASE mockbank_db OWNER " + ROLE);
        }
        try (var c = DriverManager.getConnection(url(), PG.getUsername(), PG.getPassword()); var st = c.createStatement()) {
            st.execute("ALTER SCHEMA public OWNER TO " + PG.getUsername());
            st.execute("REVOKE ALL ON SCHEMA public FROM PUBLIC");
        }
        for (String schema : new String[] {"bank_a", "bank_b"}) {
            Flyway.configure().dataSource(url(), ROLE, PASSWORD).schemas(schema).load().migrate();
        }
    }

    private static String url() {
        return "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/mockbank_db";
    }

    private static Connection connect(String schema) throws SQLException {
        return DriverManager.getConnection(url() + "?currentSchema=" + schema, ROLE, PASSWORD);
    }

    private static String one(Statement st, String sql) throws SQLException {
        try (var rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static String insert(String ref, String status, String declineCode, long amount) {
        return """
                INSERT INTO debits (external_reference, client_id, request_hash, amount_minor, currency, payment_method, status,
                                    decline_code, bank_reference)
                VALUES ('%s', 'payment-service', sha256(convert_to('%s', 'UTF8')), %d, 'NGN', 'CARD', '%s', %s, 'BKA-%s')
                """.formatted(ref, ref, amount, status, declineCode == null ? "NULL" : "'" + declineCode + "'", ref);
    }

    @Test
    void banksHaveSeparateLedgers() throws SQLException {
        try (var a = connect("bank_a"); var sa = a.createStatement(); var b = connect("bank_b"); var sb = b.createStatement()) {
            sa.execute(insert("PSSP-sep-0001", "SUCCEEDED", null, 100));
            assertThat(one(sb, "SELECT count(*) FROM debits WHERE external_reference = 'PSSP-sep-0001'")).isEqualTo("0");
            sb.execute(insert("PSSP-sep-0001", "SUCCEEDED", null, 100));
            assertThatThrownBy(() -> sa.execute("CREATE TABLE public.x (id int)")).hasMessageContaining("permission denied");
        }
    }

    @Test
    void ledgerIsAppendOnly() throws SQLException {
        try (var c = connect("bank_a"); var st = c.createStatement()) {
            st.execute(insert("PSSP-app-0001", "SUCCEEDED", null, 500));
            assertThatThrownBy(() -> st.execute("UPDATE debits SET amount_minor = 1")).hasMessageContaining("append-only");
            assertThatThrownBy(() -> st.execute("DELETE FROM debits")).hasMessageContaining("append-only");
            assertThatThrownBy(() -> st.execute("TRUNCATE debits CASCADE")).hasMessageContaining("append-only");
        }
    }

    @Test
    void aReferenceIsDebitedAtMostOnce() throws SQLException {
        try (var c = connect("bank_a"); var st = c.createStatement()) {
            st.execute(insert("PSSP-once-001", "SUCCEEDED", null, 700));
            assertThatThrownBy(() -> st.execute(insert("PSSP-once-001", "SUCCEEDED", null, 700).replace("'BKA-PSSP-once-001'", "'BKA-other'")))
                    .hasMessageContaining("debits_external_reference_key");
        }
    }

    @Test
    void constraintsRejectBadDebits() throws SQLException {
        try (var c = connect("bank_a"); var st = c.createStatement()) {
            assertThatThrownBy(() -> st.execute(insert("PSSP-bad-0001", "SUCCEEDED", null, 0))).hasMessageContaining("amount_minor");
            assertThatThrownBy(() -> st.execute(insert("PSSP-bad-0002", "DECLINED", null, 10))).hasMessageContaining("decline_code");
            assertThatThrownBy(() -> st.execute(insert("PSSP-bad-0003", "SUCCEEDED", "DO_NOT_HONOUR", 10))).hasMessageContaining("decline_code");
            assertThatThrownBy(() -> st.execute(insert("short", "SUCCEEDED", null, 10))).hasMessageContaining("external_reference");
        }
    }
}
