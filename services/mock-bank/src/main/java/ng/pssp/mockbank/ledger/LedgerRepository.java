package ng.pssp.mockbank.ledger;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

// The debit ledger is append-only in the database; a reference is processed at most once
@Repository
public class LedgerRepository {

    private static final String COLUMNS = "id, client_id, request_hash, external_reference, bank_reference, status, decline_code, "
            + "amount_minor, currency, processed_at";

    private final JdbcClient jdbc;

    public LedgerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Stored(UUID id, String clientId, byte[] requestHash, DebitResult result) {
    }

    public record RecordResult(Stored debit, boolean created) {
    }

    public record NewDebit(String clientId, DebitRequest request, byte[] requestHash, boolean succeeded, String declineCode,
                           String bankReference, int callbacks, long callbackDelayMs) {
    }

    // Concurrent requests with one reference queue on an advisory lock; later ones find the first one's debit
    @Transactional
    public RecordResult record(NewDebit d) {
        DebitRequest r = d.request();
        jdbc.sql("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(?, 0))").param(r.externalReference()).query(Integer.class).single();
        Optional<Stored> existing = find(r.externalReference());
        if (existing.isPresent()) {
            return new RecordResult(existing.get(), false);
        }
        Stored created = jdbc.sql("""
                        INSERT INTO debits (external_reference, client_id, request_hash, amount_minor, currency, payment_method,
                                            merchant_id, status, decline_code, bank_reference, callback_url)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """ + " RETURNING " + COLUMNS)
                .params(r.externalReference(), d.clientId(), d.requestHash(), r.amountMinor(), r.currency(), r.paymentMethod().name(),
                        r.merchantId(), d.succeeded() ? "SUCCEEDED" : "DECLINED", d.declineCode(), d.bankReference(), r.callbackUrl())
                .query(this::map)
                .single();
        for (int i = 0; i < d.callbacks(); i++) {
            jdbc.sql("INSERT INTO callbacks (debit_id, next_attempt_at) VALUES (?, now() + ? * interval '1 millisecond')")
                    .params(created.id(), d.callbackDelayMs())
                    .update();
        }
        return new RecordResult(created, true);
    }

    public Optional<Stored> find(String externalReference) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM debits WHERE external_reference = ?").param(externalReference).query(this::map).optional();
    }

    public List<LedgerSummary> summary() {
        return jdbc.sql("""
                        SELECT currency,
                               count(*) FILTER (WHERE status = 'SUCCEEDED') AS succeeded_count,
                               coalesce(sum(amount_minor) FILTER (WHERE status = 'SUCCEEDED'), 0) AS succeeded_amount,
                               count(*) FILTER (WHERE status = 'DECLINED') AS declined_count
                        FROM debits GROUP BY currency ORDER BY currency
                        """)
                .query((rs, n) -> new LedgerSummary(rs.getString("currency"), rs.getLong("succeeded_count"),
                        rs.getLong("succeeded_amount"), rs.getLong("declined_count")))
                .list();
    }

    private Stored map(ResultSet rs, int row) throws SQLException {
        return new Stored(rs.getObject("id", UUID.class), rs.getString("client_id"), rs.getBytes("request_hash"),
                new DebitResult(rs.getString("external_reference"), rs.getString("bank_reference"), rs.getString("status"),
                        rs.getString("decline_code"), rs.getLong("amount_minor"), rs.getString("currency"),
                        rs.getObject("processed_at", OffsetDateTime.class)));
    }
}
