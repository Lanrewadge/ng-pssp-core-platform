package ng.pssp.payment.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ng.pssp.payment.domain.Currency;
import ng.pssp.payment.domain.IllegalTransitionException;
import ng.pssp.payment.domain.Payment;
import ng.pssp.payment.domain.PaymentEvent;
import ng.pssp.payment.domain.PaymentMethod;
import ng.pssp.payment.domain.PaymentStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

// Status changes go through the payments triggers, which write the event and the outbox row in the same transaction
@Repository
public class PaymentRepository {

    private static final String COLUMNS = """
            id, merchant_id, merchant_code, merchant_reference, amount_minor, currency, payment_method, status,
            provider_reference, failure_code, created_at, updated_at, version
            """;

    private final JdbcClient jdbc;

    public PaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Stored(Payment payment, byte[] requestHash) {
    }

    public record InsertResult(Stored stored, boolean created) {
    }

    public Optional<Stored> findByIdempotencyKey(String merchantCode, byte[] keyHash) {
        return jdbc.sql("SELECT " + COLUMNS + ", request_hash FROM payments WHERE merchant_code = ? AND idempotency_key_hash = ?")
                .params(merchantCode, keyHash)
                .query((rs, n) -> new Stored(map(rs, n), rs.getBytes("request_hash")))
                .optional();
    }

    // Concurrent requests with one key queue on an advisory lock; later ones find the first one's payment
    @Transactional
    public InsertResult insertOnce(NewPayment p, String correlationId) {
        setContext(correlationId, null);
        jdbc.sql("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?, 0))")
                .param(p.merchantCode() + ":" + HexFormat.of().formatHex(p.idempotencyKeyHash()))
                .query(Integer.class)
                .single();
        Optional<Stored> existing = findByIdempotencyKey(p.merchantCode(), p.idempotencyKeyHash());
        if (existing.isPresent()) {
            return new InsertResult(existing.get(), false);
        }
        Payment created = jdbc.sql("""
                        INSERT INTO payments (merchant_id, merchant_code, merchant_reference, amount_minor, currency, payment_method, status,
                                              customer_reference, customer_email, customer_country, description, return_url, metadata,
                                              idempotency_key_hash, request_hash)
                        VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                        """ + " RETURNING " + COLUMNS)
                .params(p.merchantId(), p.merchantCode(), p.merchantReference(), p.amountMinor(), p.currency(), p.paymentMethod().name(),
                        p.customerReference(), p.customerEmail(), p.customerCountry(), p.description(), p.returnUrl(), p.metadataJson(),
                        p.idempotencyKeyHash(), p.requestHash())
                .query(this::map)
                .single();
        return new InsertResult(new Stored(created, p.requestHash()), true);
    }

    public Optional<Payment> findForMerchant(UUID id, String merchantCode) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE id = ? AND merchant_code = ?")
                .params(id, merchantCode)
                .query(this::map)
                .optional();
    }

    public List<PaymentEvent> events(UUID paymentId) {
        return jdbc.sql("""
                        SELECT event_version, event_type, previous_status, new_status, reason, occurred_at
                        FROM payment_events WHERE payment_id = ? ORDER BY event_version
                        """)
                .param(paymentId)
                .query((rs, n) -> new PaymentEvent(
                        rs.getInt("event_version"),
                        rs.getString("event_type"),
                        rs.getString("previous_status") == null ? null : PaymentStatus.valueOf(rs.getString("previous_status")),
                        PaymentStatus.valueOf(rs.getString("new_status")),
                        rs.getString("reason"),
                        rs.getObject("occurred_at", OffsetDateTime.class)))
                .list();
    }

    // Cancelling an already cancelled payment returns it unchanged, so a retried cancel is harmless
    @Transactional
    public Optional<Payment> cancel(UUID id, String merchantCode, String correlationId, String reason) {
        Optional<Payment> current = jdbc.sql("SELECT " + COLUMNS + " FROM payments WHERE id = ? AND merchant_code = ? FOR UPDATE")
                .params(id, merchantCode)
                .query(this::map)
                .optional();
        if (current.isEmpty() || current.get().status() == PaymentStatus.CANCELLED) {
            return current;
        }
        if (!current.get().status().isCancellable()) {
            throw new IllegalTransitionException(current.get().status(), PaymentStatus.CANCELLED);
        }
        setContext(correlationId, reason);
        return Optional.of(jdbc.sql("UPDATE payments SET status = 'CANCELLED' WHERE id = ? RETURNING " + COLUMNS)
                .param(id)
                .query(this::map)
                .single());
    }

    public List<Currency> currencies() {
        return jdbc.sql("SELECT code, name, exponent FROM currencies ORDER BY code")
                .query((rs, n) -> new Currency(rs.getString("code"), rs.getString("name"), rs.getInt("exponent")))
                .list();
    }

    public boolean currencyExists(String code) {
        return jdbc.sql("SELECT count(*) FROM currencies WHERE code = ?").param(code).query(Long.class).single() > 0;
    }

    private void setContext(String correlationId, String reason) {
        jdbc.sql("SELECT set_config('pssp.correlation_id', ?, true), set_config('pssp.status_reason', ?, true)")
                .params(correlationId == null ? "" : correlationId, reason == null ? "" : reason)
                .query((rs, n) -> 1)
                .single();
    }

    private Payment map(ResultSet rs, int row) throws SQLException {
        return new Payment(
                rs.getObject("id", UUID.class),
                rs.getObject("merchant_id", UUID.class),
                rs.getString("merchant_code"),
                rs.getString("merchant_reference"),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                PaymentMethod.valueOf(rs.getString("payment_method")),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("provider_reference"),
                rs.getString("failure_code"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class),
                rs.getInt("version"));
    }
}
