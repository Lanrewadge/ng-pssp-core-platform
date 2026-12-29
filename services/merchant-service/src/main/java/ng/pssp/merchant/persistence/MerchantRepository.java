package ng.pssp.merchant.persistence;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import ng.pssp.merchant.domain.Merchant;
import ng.pssp.merchant.domain.MerchantStatus;
import ng.pssp.merchant.domain.PaymentMethod;
import ng.pssp.merchant.domain.StatusChange;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class MerchantRepository {

    private static final String SELECT = """
            SELECT m.id, m.merchant_code, m.legal_name, m.country_code, m.status, m.max_amount_minor, m.keycloak_client_id,
                   coalesce((SELECT array_agg(c.currency_code::text ORDER BY c.currency_code)
                             FROM merchant_currencies c WHERE c.merchant_id = m.id), '{}') AS currencies,
                   coalesce((SELECT array_agg(p.payment_method::text ORDER BY p.payment_method)
                             FROM merchant_payment_methods p WHERE p.merchant_id = m.id), '{}') AS payment_methods
            FROM merchants m
            """;

    private final JdbcClient jdbc;

    public MerchantRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Merchant> findByCode(String merchantCode) {
        return jdbc.sql(SELECT + " WHERE m.merchant_code = ?").param(merchantCode).query(this::map).optional();
    }

    public Optional<Merchant> findByClientId(String keycloakClientId) {
        return jdbc.sql(SELECT + " WHERE m.keycloak_client_id = ?").param(keycloakClientId).query(this::map).optional();
    }

    public List<Merchant> list(MerchantStatus status, int limit, int offset) {
        return jdbc.sql(SELECT + " WHERE (?::text IS NULL OR m.status = ?::text) ORDER BY m.created_at, m.merchant_code LIMIT ? OFFSET ?")
                .param(status == null ? null : status.name())
                .param(status == null ? null : status.name())
                .param(limit)
                .param(offset)
                .query(this::map)
                .list();
    }

    public boolean existsByCode(String merchantCode) {
        return jdbc.sql("SELECT count(*) FROM merchants WHERE merchant_code = ?").param(merchantCode).query(Long.class).single() > 0;
    }

    public Set<String> knownCurrencies() {
        return Set.copyOf(jdbc.sql("SELECT code::text FROM currencies").query(String.class).list());
    }

    @Transactional
    public void insert(Merchant m, String actor) {
        setAuditContext(actor, null);
        jdbc.sql("""
                INSERT INTO merchants (id, merchant_code, legal_name, country_code, status, max_amount_minor, keycloak_client_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """)
                .params(m.id(), m.merchantCode(), m.legalName(), m.countryCode(), m.status().name(), m.maxAmountMinor(), m.keycloakClientId())
                .update();
        writeCurrencies(m.id(), m.currencies());
        writePaymentMethods(m.id(), m.paymentMethods());
    }

    @Transactional
    public void changeStatus(UUID id, MerchantStatus from, MerchantStatus to, String reason, String actor) {
        setAuditContext(actor, reason);
        int rows = jdbc.sql("UPDATE merchants SET status = ? WHERE id = ? AND status = ?")
                .params(to.name(), id, from.name())
                .update();
        if (rows != 1) {
            throw new ConcurrentStatusChangeException();
        }
    }

    @Transactional
    public void updateSettings(UUID id, Set<String> currencies, Set<PaymentMethod> methods, Long maxAmountMinor, String actor) {
        setAuditContext(actor, null);
        if (currencies != null) {
            jdbc.sql("DELETE FROM merchant_currencies WHERE merchant_id = ?").param(id).update();
            writeCurrencies(id, currencies);
        }
        if (methods != null) {
            jdbc.sql("DELETE FROM merchant_payment_methods WHERE merchant_id = ?").param(id).update();
            writePaymentMethods(id, methods);
        }
        jdbc.sql("UPDATE merchants SET max_amount_minor = coalesce(?, max_amount_minor) WHERE id = ?")
                .params(maxAmountMinor, id)
                .update();
    }

    public List<StatusChange> statusHistory(UUID id) {
        return jdbc.sql("SELECT from_status, to_status, reason, changed_by, changed_at FROM merchant_status_history WHERE merchant_id = ? ORDER BY id")
                .param(id)
                .query((rs, n) -> new StatusChange(
                        rs.getString("from_status") == null ? null : MerchantStatus.valueOf(rs.getString("from_status")),
                        MerchantStatus.valueOf(rs.getString("to_status")),
                        rs.getString("reason"),
                        rs.getString("changed_by"),
                        rs.getObject("changed_at", OffsetDateTime.class)))
                .list();
    }

    private void setAuditContext(String actor, String reason) {
        jdbc.sql("SELECT set_config('pssp.actor', ?, true), set_config('pssp.status_reason', ?, true)")
                .params(actor, reason == null ? "" : reason)
                .query((rs, n) -> 1)
                .single();
    }

    private void writeCurrencies(UUID id, Set<String> currencies) {
        for (String c : currencies) {
            jdbc.sql("INSERT INTO merchant_currencies (merchant_id, currency_code) VALUES (?, ?)").params(id, c).update();
        }
    }

    private void writePaymentMethods(UUID id, Set<PaymentMethod> methods) {
        for (PaymentMethod p : methods) {
            jdbc.sql("INSERT INTO merchant_payment_methods (merchant_id, payment_method) VALUES (?, ?)").params(id, p.name()).update();
        }
    }

    private Merchant map(ResultSet rs, int row) throws SQLException {
        SortedSet<PaymentMethod> methods = strings(rs.getArray("payment_methods")).stream()
                .map(PaymentMethod::valueOf)
                .collect(Collectors.toCollection(TreeSet::new));
        return new Merchant(
                rs.getObject("id", UUID.class),
                rs.getString("merchant_code"),
                rs.getString("legal_name"),
                rs.getString("country_code"),
                MerchantStatus.valueOf(rs.getString("status")),
                strings(rs.getArray("currencies")),
                methods,
                rs.getLong("max_amount_minor"),
                rs.getString("keycloak_client_id"));
    }

    private static SortedSet<String> strings(Array array) throws SQLException {
        return new TreeSet<>(Arrays.asList((String[]) array.getArray()));
    }
}
