package ng.pssp.mockbank.callback;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import ng.pssp.mockbank.BankProperties;
import ng.pssp.mockbank.security.Signatures;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

// Delivers signed callbacks with exponential back-off; one replica per bank, so no row locking is needed
@Component
public class CallbackDispatcher {

    private static final Logger log = LoggerFactory.getLogger(CallbackDispatcher.class);
    private static final Duration MAX_BACKOFF = Duration.ofMinutes(1);

    private final JdbcClient jdbc;
    private final BankProperties props;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public CallbackDispatcher(JdbcClient jdbc, BankProperties props, JsonMapper json) {
        this.jdbc = jdbc;
        this.props = props;
        this.json = json;
    }

    record Due(long id, int attempts, String url, DebitNotification notification) {
    }

    @Scheduled(fixedDelayString = "${bank.callback.poll-interval}")
    public void deliverDue() {
        List<Due> due = jdbc.sql("""
                        SELECT c.id, c.attempts, d.callback_url, d.id AS debit_id, d.external_reference, d.bank_reference, d.status,
                               d.decline_code, d.amount_minor, d.currency, d.processed_at
                        FROM callbacks c JOIN debits d ON d.id = c.debit_id
                        WHERE c.delivered_at IS NULL AND c.gave_up_at IS NULL AND c.next_attempt_at <= now()
                        ORDER BY c.id LIMIT 50
                        """)
                .query((rs, n) -> new Due(rs.getLong("id"), rs.getInt("attempts"), rs.getString("callback_url"),
                        new DebitNotification(rs.getObject("debit_id", UUID.class), props.id(), rs.getString("external_reference"),
                                rs.getString("bank_reference"), rs.getString("status"), rs.getString("decline_code"),
                                rs.getLong("amount_minor"), rs.getString("currency"), rs.getObject("processed_at", OffsetDateTime.class))))
                .list();
        due.forEach(this::deliver);
    }

    private void deliver(Due d) {
        String body = json.writeValueAsString(d.notification());
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        int status;
        try {
            HttpResponse<Void> r = http.send(HttpRequest.newBuilder(URI.create(d.url()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("X-Bank-Id", props.id())
                    .header("X-Bank-Timestamp", timestamp)
                    .header("X-Bank-Signature", Signatures.sign(props.callbackSecret(), timestamp, body))
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build(), HttpResponse.BodyHandlers.discarding());
            status = r.statusCode();
        } catch (java.io.IOException e) {
            status = 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (status >= 200 && status < 300) {
            jdbc.sql("UPDATE callbacks SET attempts = attempts + 1, delivered_at = now(), last_status = ? WHERE id = ?")
                    .params(status, d.id()).update();
            log.info("callback delivered bank_id={} debit_id={}", props.id(), d.notification().notificationId());
            return;
        }
        int attempts = d.attempts() + 1;
        long backoff = Math.min(MAX_BACKOFF.toMillis(), props.callback().retryDelay().toMillis() << Math.min(attempts - 1, 16));
        boolean giveUp = attempts >= props.callback().maxAttempts();
        jdbc.sql("""
                        UPDATE callbacks SET attempts = ?, last_status = ?, next_attempt_at = now() + ? * interval '1 millisecond',
                                             gave_up_at = CASE WHEN ? THEN now() END
                        WHERE id = ?
                        """)
                .params(attempts, status, backoff, giveUp, d.id()).update();
        log.warn("callback failed bank_id={} debit_id={} http_status={} attempts={} gave_up={}", props.id(),
                d.notification().notificationId(), status, attempts, giveUp);
    }
}
